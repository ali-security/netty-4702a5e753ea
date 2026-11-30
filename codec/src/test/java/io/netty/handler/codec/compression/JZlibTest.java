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
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.DecoderException;

import java.io.ByteArrayOutputStream;
import java.util.zip.GZIPOutputStream;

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
}
