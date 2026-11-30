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
package io.netty.handler.codec.http.websocketx;

import static io.netty.handler.codec.http.HttpHeaders.Values.*;
import static io.netty.handler.codec.http.HttpVersion.*;
import io.netty.buffer.ByteBuf;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.http.DefaultHttpRequest;
import io.netty.handler.codec.http.HttpChunkAggregator;
import io.netty.handler.codec.http.HttpHeaders.Names;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpRequestDecoder;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpResponseDecoder;
import io.netty.handler.codec.http.HttpResponseEncoder;
import io.netty.handler.codec.http.HttpResponseStatus;

import org.junit.Assert;
import org.junit.Test;

public class WebSocketServerHandshaker13Test {

    @Test
    public void testPerformOpeningHandshake() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(
                new HttpChunkAggregator(42), new HttpRequestDecoder(), new HttpResponseEncoder());

        HttpRequest req = new DefaultHttpRequest(HTTP_1_1, HttpMethod.GET, "/chat");
        req.setHeader(Names.HOST, "server.example.com");
        req.setHeader(Names.UPGRADE, WEBSOCKET.toLowerCase());
        req.setHeader(Names.CONNECTION, "Upgrade");
        req.setHeader(Names.SEC_WEBSOCKET_KEY, "dGhlIHNhbXBsZSBub25jZQ==");
        req.setHeader(Names.SEC_WEBSOCKET_ORIGIN, "http://example.com");
        req.setHeader(Names.SEC_WEBSOCKET_PROTOCOL, "chat, superchat");
        req.setHeader(Names.SEC_WEBSOCKET_VERSION, "13");

        new WebSocketServerHandshaker13(
                "ws://example.com/chat", "chat", false, Integer.MAX_VALUE).handshake(ch, req);

        ByteBuf resBuf = ch.readOutbound();

        EmbeddedByteChannel ch2 = new EmbeddedByteChannel(new HttpResponseDecoder());
        ch2.writeInbound(resBuf);
        HttpResponse res = (HttpResponse) ch2.readInbound();

        Assert.assertEquals(
                "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", res.getHeader(Names.SEC_WEBSOCKET_ACCEPT));
        Assert.assertEquals("chat", res.getHeader(Names.SEC_WEBSOCKET_PROTOCOL));
    }

    @Test
    public void testPerformOpeningHandshakeWithConnectionTokenList() {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(
                new HttpChunkAggregator(42), new HttpRequestDecoder(), new HttpResponseEncoder());

        HttpRequest req = newRequest("keep-alive, Upgrade", WEBSOCKET.toLowerCase());

        new WebSocketServerHandshaker13(
                "ws://example.com/chat", "chat", false, Integer.MAX_VALUE).handshake(ch, req);

        ByteBuf resBuf = ch.readOutbound();

        EmbeddedByteChannel ch2 = new EmbeddedByteChannel(new HttpResponseDecoder());
        ch2.writeInbound(resBuf);
        HttpResponse res = (HttpResponse) ch2.readInbound();

        Assert.assertEquals(HttpResponseStatus.SWITCHING_PROTOCOLS, res.getStatus());
        Assert.assertEquals(
                "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", res.getHeader(Names.SEC_WEBSOCKET_ACCEPT));
    }

    @Test
    public void testHandshakeExceptionWhenConnectionHeaderIsAbsent() {
        assertHandshakeException(newRequest(null, WEBSOCKET.toLowerCase()),
                "not a WebSocket request: a |Connection| header must include a token 'Upgrade'");
    }

    @Test
    public void testHandshakeExceptionWhenInvalidConnectionHeader() {
        assertHandshakeException(newRequest("close", WEBSOCKET.toLowerCase()),
                "not a WebSocket request: a |Connection| header must include a token 'Upgrade'");
    }

    @Test
    public void testHandshakeExceptionWhenUpgradeHeaderIsAbsent() {
        assertHandshakeException(newRequest("Upgrade", null),
                "not a WebSocket request: an |Upgrade| header must containing the value 'websocket'");
    }

    @Test
    public void testHandshakeExceptionWhenInvalidUpgradeHeader() {
        assertHandshakeException(newRequest("Upgrade", "my_websocket"),
                "not a WebSocket request: an |Upgrade| header must containing the value 'websocket'");
    }

    private static HttpRequest newRequest(String connection, String upgrade) {
        HttpRequest req = new DefaultHttpRequest(HTTP_1_1, HttpMethod.GET, "/chat");
        req.setHeader(Names.HOST, "server.example.com");
        if (upgrade != null) {
            req.setHeader(Names.UPGRADE, upgrade);
        }
        if (connection != null) {
            req.setHeader(Names.CONNECTION, connection);
        }
        req.setHeader(Names.SEC_WEBSOCKET_KEY, "dGhlIHNhbXBsZSBub25jZQ==");
        req.setHeader(Names.SEC_WEBSOCKET_ORIGIN, "http://example.com");
        req.setHeader(Names.SEC_WEBSOCKET_PROTOCOL, "chat, superchat");
        req.setHeader(Names.SEC_WEBSOCKET_VERSION, "13");
        return req;
    }

    private static void assertHandshakeException(HttpRequest req, String message) {
        EmbeddedByteChannel ch = new EmbeddedByteChannel(
                new HttpChunkAggregator(42), new HttpRequestDecoder(), new HttpResponseEncoder());
        try {
            new WebSocketServerHandshaker13(
                    "ws://example.com/chat", "chat", false, Integer.MAX_VALUE).handshake(ch, req);
            Assert.fail("Expected WebSocketHandshakeException");
        } catch (WebSocketHandshakeException e) {
            Assert.assertEquals(message, e.getMessage());
        }
        Assert.assertNull(ch.readOutbound());
    }
}
