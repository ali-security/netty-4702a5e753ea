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
import io.netty.buffer.AbstractByteBufAllocator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderException;
import io.netty.util.CharsetUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import org.junit.Test;

public abstract class ZlibTest {

    private static final byte[] BYTES_LARGE = new byte[1024 * 1024];
    private static final byte[] BYTES_LARGE2 = ("<!--?xml version=\"1.0\" encoding=\"ISO-8859-1\"?-->\n" +
            "<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Strict//EN\" " +
            "\"http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd\">\n" +
            "<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"en\" lang=\"en\"><head>\n" +
            "    <title>Apache Tomcat</title>\n" +
            "</head>\n" +
            '\n' +
            "<body>\n" +
            "<h1>It works !</h1>\n" +
            '\n' +
            "<p>If you're seeing this page via a web browser, it means you've setup Tomcat successfully." +
            " Congratulations!</p>\n" +
            " \n" +
            "<p>This is the default Tomcat home page." +
            " It can be found on the local filesystem at: <code>/var/lib/tomcat7/webapps/ROOT/index.html</code></p>\n" +
            '\n' +
            "<p>Tomcat7 veterans might be pleased to learn that this system instance of Tomcat is installed with" +
            " <code>CATALINA_HOME</code> in <code>/usr/share/tomcat7</code> and <code>CATALINA_BASE</code> in" +
            " <code>/var/lib/tomcat7</code>, following the rules from" +
            " <code>/usr/share/doc/tomcat7-common/RUNNING.txt.gz</code>.</p>\n" +
            '\n' +
            "<p>You might consider installing the following packages, if you haven't already done so:</p>\n" +
            '\n' +
            "<p><b>tomcat7-docs</b>: This package installs a web application that allows to browse the Tomcat 7" +
            " documentation locally. Once installed, you can access it by clicking <a href=\"docs/\">here</a>.</p>\n" +
            '\n' +
            "<p><b>tomcat7-examples</b>: This package installs a web application that allows to access the Tomcat" +
            " 7 Servlet and JSP examples. Once installed, you can access it by clicking" +
            " <a href=\"examples/\">here</a>.</p>\n" +
            '\n' +
            "<p><b>tomcat7-admin</b>: This package installs two web applications that can help managing this Tomcat" +
            " instance. Once installed, you can access the <a href=\"manager/html\">manager webapp</a> and" +
            " the <a href=\"host-manager/html\">host-manager webapp</a>.</p><p>\n" +
            '\n' +
            "</p> \n" +
            "</body></html>\n").getBytes(CharsetUtil.UTF_8);

    static {
        Random rand = new Random();
        rand.nextBytes(BYTES_LARGE);
    }

    protected ZlibDecoder createDecoder(ZlibWrapper wrapper) {
        return createDecoder(wrapper, 0);
    }

    protected abstract ZlibDecoder createDecoder(ZlibWrapper wrapper, int maxAllocation);

    @Test
    public void testMaxAllocation() throws Exception {
        int maxAllocation = 1024;
        ZlibDecoder decoder = createDecoder(ZlibWrapper.ZLIB, maxAllocation);
        EmbeddedByteChannel chDecoder = new EmbeddedByteChannel(decoder);
        TestByteBufAllocator alloc = new TestByteBufAllocator(chDecoder.alloc());
        chDecoder.config().setAllocator(alloc);

        try {
            chDecoder.writeInbound(Unpooled.wrappedBuffer(deflate(BYTES_LARGE)));
            fail("decompressed size > maxAllocation, so should have thrown exception");
        } catch (DecoderException e) {
            assertDecompressionBufferExhausted(e);
            assertEquals(maxAllocation, alloc.getMaxAllocation());
            assertTrue(decoder.isClosed());
            assertFalse(chDecoder.finish());
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void testNegativeMaxAllocation() {
        createDecoder(ZlibWrapper.ZLIB, -1);
    }

    @Test
    public void testMaxAllocationWithInputSplitAcrossReads() throws Exception {
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.ZLIB, 2);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.ZLIB, 64);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.GZIP, 64);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.NONE, 64);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.ZLIB, 512);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.GZIP, 512);
        testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper.NONE, 512);
    }

    private void testMaxAllocationWithInputSplitAcrossReads(ZlibWrapper wrapper, int maxAllocation)
            throws Exception {
        // The whole output is smaller than maxAllocation, so no read can fill the buffer.
        byte[] data = Arrays.copyOf(BYTES_LARGE2, Math.min(maxAllocation - 1, BYTES_LARGE2.length));
        byte[] compressed = compress(wrapper, data);

        assertArrayEquals(data,
                decodeInChunks(createDecoder(wrapper, maxAllocation), compressed, compressed.length));
        assertArrayEquals(data,
                decodeInChunks(createDecoder(wrapper, maxAllocation), compressed, compressed.length / 2 + 1));
        assertArrayEquals(data,
                decodeInChunks(createDecoder(wrapper, maxAllocation), compressed, 1));
    }

    @Test
    public void testMaxAllocationWithIncompressibleInputInOneRead() throws Exception {
        testMaxAllocationWithIncompressibleInputInOneRead(600);
        testMaxAllocationWithIncompressibleInputInOneRead(1000);
        testMaxAllocationWithIncompressibleInputInOneRead(1024);
    }

    private void testMaxAllocationWithIncompressibleInputInOneRead(int size) throws Exception {
        // Random bytes do not compress, so the input is about as long as the output.
        byte[] data = Arrays.copyOf(BYTES_LARGE, size);
        byte[] compressed = compress(ZlibWrapper.ZLIB, data);

        assertArrayEquals(data,
                decodeInChunks(createDecoder(ZlibWrapper.ZLIB, 1024), compressed, compressed.length));
    }

    @Test
    public void testMaxAllocationStillLimitsOutputOfOneRead() throws Exception {
        testMaxAllocationStillLimitsOutputOfOneRead(ZlibWrapper.ZLIB, 64);
        testMaxAllocationStillLimitsOutputOfOneRead(ZlibWrapper.GZIP, 64);
        testMaxAllocationStillLimitsOutputOfOneRead(ZlibWrapper.NONE, 64);
        testMaxAllocationStillLimitsOutputOfOneRead(ZlibWrapper.ZLIB, 512);
    }

    private void testMaxAllocationStillLimitsOutputOfOneRead(ZlibWrapper wrapper, int maxAllocation)
            throws Exception {
        // A small input whose output is far larger than maxAllocation is still rejected.
        byte[] compressed = compress(wrapper, new byte[65536]);
        EmbeddedByteChannel channel = new EmbeddedByteChannel(createDecoder(wrapper, maxAllocation));

        try {
            channel.writeInbound(Unpooled.wrappedBuffer(compressed));
            fail("decompressed size > maxAllocation, so should have thrown exception");
        } catch (DecoderException e) {
            assertDecompressionBufferExhausted(e);
        }
        channel.finish();
    }

    @Test
    public void testMaxAllocationRejectsDecompressionBomb() throws Exception {
        testMaxAllocationRejectsDecompressionBomb(ZlibWrapper.ZLIB);
        testMaxAllocationRejectsDecompressionBomb(ZlibWrapper.GZIP);
        testMaxAllocationRejectsDecompressionBomb(ZlibWrapper.NONE);
    }

    private void testMaxAllocationRejectsDecompressionBomb(ZlibWrapper wrapper) throws Exception {
        // A few kilobytes of compressed zeros that expand to 4 MiB.
        int bombSize = 4 * 1024 * 1024;
        byte[] bomb = compress(wrapper, new byte[bombSize]);
        assertTrue(bomb.length < bombSize / 256);

        // Without a limit the decoder allocates as much as the stream expands to.
        assertEquals(bombSize, decodeInChunks(createDecoder(wrapper), bomb, bomb.length).length);

        int maxAllocation = 64 * 1024;
        ZlibDecoder decoder = createDecoder(wrapper, maxAllocation);
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        TestByteBufAllocator alloc = new TestByteBufAllocator(channel.alloc());
        channel.config().setAllocator(alloc);

        try {
            channel.writeInbound(Unpooled.wrappedBuffer(bomb));
            fail("decompressed size > maxAllocation, so should have thrown exception");
        } catch (DecoderException e) {
            assertDecompressionBufferExhausted(e);
        }

        // No decompression buffer was allowed to grow beyond maxAllocation,
        // and none of the partially decompressed data was forwarded.
        assertEquals(maxAllocation, alloc.getMaxAllocation());
        assertNull(channel.readInbound());
        assertTrue(decoder.isClosed());

        // The rest of the stream is discarded rather than decompressed.
        assertFalse(channel.writeInbound(Unpooled.wrappedBuffer(bomb)));
        assertNull(channel.readInbound());
        assertEquals(maxAllocation, alloc.getMaxAllocation());
        assertFalse(channel.finish());
    }

    @Test
    public void testDecodeWithoutMaxAllocation() throws Exception {
        testDecodeWithoutMaxAllocation(ZlibWrapper.ZLIB);
        testDecodeWithoutMaxAllocation(ZlibWrapper.GZIP);
        testDecodeWithoutMaxAllocation(ZlibWrapper.NONE);
    }

    private void testDecodeWithoutMaxAllocation(ZlibWrapper wrapper) throws Exception {
        byte[][] inputs = { BYTES_LARGE2, BYTES_LARGE, new byte[65536] };
        for (byte[] data: inputs) {
            byte[] compressed = compress(wrapper, data);
            assertArrayEquals(data, decodeInChunks(createDecoder(wrapper), compressed, compressed.length));
            assertArrayEquals(data, decodeInChunks(createDecoder(wrapper), compressed, compressed.length / 2 + 1));
            // Highly compressible input split into tiny reads must still be fully drained on every read.
            int smallChunkSize = data.length > 65536 ? 4096 : 1;
            assertArrayEquals(data, decodeInChunks(createDecoder(wrapper), compressed, smallChunkSize));
        }
    }

    private static void assertDecompressionBufferExhausted(DecoderException e) {
        Throwable cause = e.getCause();
        assertTrue("expected CompressionException but was: " + cause, cause instanceof CompressionException);
        assertTrue(cause.getMessage(), cause.getMessage().startsWith("Decompression buffer has reached maximum size"));
    }

    private static byte[] decodeInChunks(ZlibDecoder decoder, byte[] compressed, int chunkSize) {
        EmbeddedByteChannel channel = new EmbeddedByteChannel(decoder);
        ByteBuf all = Unpooled.buffer();
        for (int offset = 0; offset < compressed.length; offset += chunkSize) {
            int length = Math.min(chunkSize, compressed.length - offset);
            channel.writeInbound(Unpooled.wrappedBuffer(compressed, offset, length));
            readAll(channel, all);
        }
        channel.finish();
        readAll(channel, all);

        byte[] bytes = new byte[all.readableBytes()];
        all.readBytes(bytes);
        return bytes;
    }

    private static void readAll(EmbeddedByteChannel channel, ByteBuf all) {
        for (;;) {
            ByteBuf buf = (ByteBuf) channel.readInbound();
            if (buf == null) {
                break;
            }
            all.writeBytes(buf);
        }
    }

    private static byte[] compress(ZlibWrapper wrapper, byte[] bytes) throws IOException {
        switch (wrapper) {
        case ZLIB:
            return deflate(bytes);
        case GZIP:
            return gzip(bytes);
        case NONE:
            return rawDeflate(bytes);
        default:
            throw new IllegalArgumentException("unsupported wrapper: " + wrapper);
        }
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream stream = new GZIPOutputStream(out);
        stream.write(bytes);
        stream.close();
        return out.toByteArray();
    }

    private static byte[] deflate(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OutputStream stream = new DeflaterOutputStream(out);
        stream.write(bytes);
        stream.close();
        return out.toByteArray();
    }

    private static byte[] rawDeflate(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            OutputStream stream = new DeflaterOutputStream(out, deflater);
            stream.write(bytes);
            stream.close();
        } finally {
            deflater.end();
        }
        return out.toByteArray();
    }

    private static final class TestByteBufAllocator extends AbstractByteBufAllocator {
        private final ByteBufAllocator wrapped;
        private int maxAllocation;

        TestByteBufAllocator(ByteBufAllocator wrapped) {
            this.wrapped = wrapped;
        }

        public int getMaxAllocation() {
            return maxAllocation;
        }

        @Override
        protected ByteBuf newHeapBuffer(int initialCapacity, int maxCapacity) {
            maxAllocation = Math.max(maxAllocation, maxCapacity);
            return wrapped.heapBuffer(initialCapacity, maxCapacity);
        }

        @Override
        protected ByteBuf newDirectBuffer(int initialCapacity, int maxCapacity) {
            maxAllocation = Math.max(maxAllocation, maxCapacity);
            return wrapped.directBuffer(initialCapacity, maxCapacity);
        }

        @Override
        public ByteBuf ioBuffer() {
            return heapBuffer();
        }

        @Override
        public void shutdown() {
            wrapped.shutdown();
        }

        @Override
        public boolean isShutdown() {
            return wrapped.isShutdown();
        }

        @Override
        public boolean isTerminated() {
            return wrapped.isTerminated();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            return wrapped.awaitTermination(timeout, unit);
        }
    }
}
