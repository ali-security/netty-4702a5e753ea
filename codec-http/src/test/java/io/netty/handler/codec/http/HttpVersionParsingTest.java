/*
 * Copyright 2025 The Netty Project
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

import org.junit.Test;

public class HttpVersionParsingTest {

    private static final String[] INVALID_PROTOCOLS = {
            "HTTP ",
            " HTTP",
            "H TTP",
            " HTTP ",
            "HTTP\r",
            "HTTP\n",
            "HTTP\r\n",
            "HTT\rP",
            "HTT\nP",
            "HTT\r\nP",
            "\rHTTP",
            "\nHTTP",
            "\r\nHTTP",
            " \r\nHTTP",
            "\r \nHTTP",
            "\r\n HTTP",
            "\r\nHTTP ",
            "\nHTTP ",
            "\rHTTP ",
            "\r HTTP",
            " \rHTTP",
            "\n HTTP",
            " \nHTTP",
            "HTTP \n",
            "HTTP \r",
            " HTTP\r",
            " HTTP\n",
            "HTT\nTP",
            "HTT\rTP",
            " HTT\rP",
            " HTT\nP"
    };

    @Test
    public void testStandardVersions() {
        HttpVersion v10 = HttpVersion.valueOf("HTTP/1.0");
        HttpVersion v11 = HttpVersion.valueOf("HTTP/1.1");

        assertSame(HttpVersion.HTTP_1_0, v10);
        assertSame(HttpVersion.HTTP_1_1, v11);

        assertEquals("HTTP", v10.getProtocolName());
        assertEquals(1, v10.getMajorVersion());
        assertEquals(0, v10.getMinorVersion());

        assertEquals("HTTP", v11.getProtocolName());
        assertEquals(1, v11.getMajorVersion());
        assertEquals(1, v11.getMinorVersion());
    }

    @Test
    public void testLowerCaseProtocolNameNonStrict() {
        HttpVersion version = HttpVersion.valueOf("http/1.1");
        assertEquals("HTTP", version.getProtocolName());
        assertEquals(1, version.getMajorVersion());
        assertEquals(1, version.getMinorVersion());
        assertEquals("HTTP/1.1", version.getText());
    }

    @Test
    public void testMixedCaseProtocolNameNonStrict() {
        HttpVersion version = HttpVersion.valueOf("hTtP/1.0");
        assertEquals("HTTP", version.getProtocolName());
        assertEquals(1, version.getMajorVersion());
        assertEquals(0, version.getMinorVersion());
        assertEquals("HTTP/1.0", version.getText());
    }

    @Test
    public void testCustomLowerCaseProtocolNonStrict() {
        HttpVersion version = HttpVersion.valueOf("mqtt/5.0");
        assertEquals("MQTT", version.getProtocolName());
        assertEquals(5, version.getMajorVersion());
        assertEquals(0, version.getMinorVersion());
        assertEquals("MQTT/5.0", version.getText());
    }

    @Test
    public void testCustomVersionNonStrict() {
        HttpVersion version = HttpVersion.valueOf("MyProto/2.3");
        assertEquals("MYPROTO", version.getProtocolName()); // uppercased
        assertEquals(2, version.getMajorVersion());
        assertEquals(3, version.getMinorVersion());
        assertEquals("MYPROTO/2.3", version.getText());
    }

    @Test(expected = IllegalArgumentException.class)
    public void testInvalidFormatMissingSlash() {
        HttpVersion.valueOf("HTTP1.1");
    }

    @Test(expected = IllegalArgumentException.class)
    public void testInvalidFormatWhitespaceInProtocol() {
        HttpVersion.valueOf("HT TP/1.1");
    }

    @Test
    public void httpVersionMustRejectIllegalTokens() {
        for (String protocol : INVALID_PROTOCOLS) {
            HttpVersion httpVersion;
            try {
                httpVersion = new HttpVersion(protocol, 1, 0, true);
            } catch (IllegalArgumentException ignore) {
                // Throwing is good.
                continue;
            }
            // If no exception is thrown, then the version must have been sanitized and made safe.
            assertTrue(protocol, HttpCodecUtil.isEncodingSafeStartLineToken(httpVersion.getText()));
            assertTrue(protocol, HttpCodecUtil.isEncodingSafeStartLineToken(httpVersion.toString()));
        }
    }

    @Test
    public void httpVersionTextMustRejectIllegalTokens() {
        for (String protocol : INVALID_PROTOCOLS) {
            HttpVersion httpVersion;
            try {
                httpVersion = new HttpVersion(protocol + "/1.0", true);
            } catch (IllegalArgumentException ignore) {
                // Throwing is good.
                continue;
            }
            // If no exception is thrown, then the version must have been sanitized and made safe.
            assertTrue(protocol, HttpCodecUtil.isEncodingSafeStartLineToken(httpVersion.getText()));
        }
    }
}
