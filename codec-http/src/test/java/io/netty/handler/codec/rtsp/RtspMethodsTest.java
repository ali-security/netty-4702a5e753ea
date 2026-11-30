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
package io.netty.handler.codec.rtsp;

import io.netty.handler.codec.http.HttpMethod;
import org.junit.Test;

import static org.junit.Assert.*;

public class RtspMethodsTest {

    private static final HttpMethod[] CACHED_METHODS = {
            RtspMethods.OPTIONS, RtspMethods.DESCRIBE, RtspMethods.ANNOUNCE, RtspMethods.SETUP,
            RtspMethods.PLAY, RtspMethods.PAUSE, RtspMethods.TEARDOWN, RtspMethods.GET_PARAMETER,
            RtspMethods.SET_PARAMETER, RtspMethods.REDIRECT, RtspMethods.RECORD
    };

    @Test
    public void valueOfReturnsCachedConstants() {
        for (HttpMethod method : CACHED_METHODS) {
            assertSame(method, RtspMethods.valueOf(method.getName()));
        }
    }

    @Test
    public void valueOfIsCaseInsensitiveForCachedMethods() {
        assertSame(RtspMethods.PLAY, RtspMethods.valueOf("play"));
        assertSame(RtspMethods.SETUP, RtspMethods.valueOf("setup"));
    }

    @Test
    public void valueOfRejectsNulPaddedCachedMethodName() {
        assertRejected("\u0000PLAY");
    }

    @Test
    public void valueOfRejectsNulPaddedCachedMethodNameTrailing() {
        assertRejected("SETUP\u0000");
    }

    @Test
    public void valueOfRejectsCarriageReturnPaddedCachedMethodName() {
        assertRejected("\rTEARDOWN");
    }

    @Test
    public void valueOfDoesNotReturnCachedConstantForControlBytePaddedName() {
        try {
            HttpMethod result = RtspMethods.valueOf("\u0000PLAY");
            assertNotSame(RtspMethods.PLAY, result);
        } catch (IllegalArgumentException expected) {
            // Correct outcome.
        }
    }

    @Test
    public void valueOfRejectsControlBytePaddedCachedMethodNames() {
        for (HttpMethod method : CACHED_METHODS) {
            String name = method.getName();
            for (char c = 0; c <= 0x9f; c ++) {
                if (!Character.isISOControl(c)) {
                    continue;
                }
                assertRejected(c + name);
                assertRejected(name + c);
                assertRejected(c + name + c);
            }
        }
    }

    private static void assertRejected(String name) {
        try {
            HttpMethod result = RtspMethods.valueOf(name);
            fail("Method name containing a control character must be rejected: " + escape(name) +
                    " was mapped to " + result);
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    private static String escape(String name) {
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < name.length(); i ++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c)) {
                buf.append("\\u").append(String.format("%04x", (int) c));
            } else {
                buf.append(c);
            }
        }
        return buf.toString();
    }
}
