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

import io.netty.channel.embedded.EmbeddedMessageChannel;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.compression.ZlibWrapper;

import org.junit.Assert;
import org.junit.Test;

public class HttpContentCompressorTest {
    @Test
    public void testGetTargetContentEncoding() throws Exception {
        HttpContentCompressor compressor = new HttpContentCompressor();

        String[] tests = {
            // Accept-Encoding -> Content-Encoding
            "", null,
            "*", "gzip",
            "*;q=0.0", null,
            "gzip", "gzip",
            "compress, gzip;q=0.5", "gzip",
            "gzip; q=0.5, identity", "gzip",
            "gzip ; q=0.1", "gzip",
            "gzip; q=0, deflate", "deflate",
            " deflate ; q=0 , *;q=0.5", "gzip",
        };
        for (int i = 0; i < tests.length; i += 2) {
            String acceptEncoding = tests[i];
            String contentEncoding = tests[i + 1];
            ZlibWrapper targetWrapper = compressor.determineWrapper(acceptEncoding);
            String targetEncoding = null;
            if (targetWrapper != null) {
                switch (targetWrapper) {
                case GZIP:
                    targetEncoding = "gzip";
                    break;
                case ZLIB:
                    targetEncoding = "deflate";
                    break;
                default:
                    Assert.fail();
                }
            }
            Assert.assertEquals(contentEncoding, targetEncoding);
        }
    }

    @Test
    public void testPipelineDepthLimited() throws Exception {
        EmbeddedMessageChannel ch = new EmbeddedMessageChannel(new HttpContentCompressor(6, 15, 8, 2));
        Assert.assertTrue(ch.writeInbound(newRequest()));
        Assert.assertTrue(ch.writeInbound(newRequest()));

        try {
            ch.writeInbound(newRequest());
            Assert.fail();
        } catch (DecoderException e) {
            Assert.assertTrue(e.getCause() instanceof IllegalStateException);
        }

        // Only the requests within the limit must have been forwarded.
        Assert.assertNotNull(ch.readInbound());
        Assert.assertNotNull(ch.readInbound());
        Assert.assertNull(ch.readInbound());

        // Once a response is written, a new pipelined request is accepted again.
        Assert.assertTrue(ch.writeOutbound(new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.OK)));
        Assert.assertNotNull(ch.readOutbound());
        Assert.assertTrue(ch.writeInbound(newRequest()));
        Assert.assertNotNull(ch.readInbound());

        Assert.assertFalse(ch.finish());
    }

    @Test
    public void testDefaultPipelineDepthLimited() throws Exception {
        EmbeddedMessageChannel ch = new EmbeddedMessageChannel(new HttpContentCompressor());
        for (int i = 0; i < HttpContentEncoder.DEFAULT_MAX_PIPELINE_DEPTH; i++) {
            ch.writeInbound(newRequest());
        }

        try {
            ch.writeInbound(newRequest());
            Assert.fail();
        } catch (DecoderException e) {
            Assert.assertTrue(e.getCause() instanceof IllegalStateException);
        }

        int forwarded = 0;
        while (ch.readInbound() != null) {
            forwarded++;
        }
        Assert.assertEquals(HttpContentEncoder.DEFAULT_MAX_PIPELINE_DEPTH, forwarded);
        Assert.assertFalse(ch.finish());
    }

    @Test
    public void testInvalidMaxPipelineDepth() throws Exception {
        try {
            new HttpContentCompressor(6, 15, 8, 0);
            Assert.fail();
        } catch (IllegalArgumentException e) {
            // Expected
        }
    }

    private static HttpRequest newRequest() {
        HttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
        request.setHeader(HttpHeaders.Names.ACCEPT_ENCODING, "gzip");
        return request;
    }
}
