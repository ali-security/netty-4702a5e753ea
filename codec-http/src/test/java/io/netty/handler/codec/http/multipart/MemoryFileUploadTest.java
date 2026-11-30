/*
 * Copyright 2016 The Netty Project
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
package io.netty.handler.codec.http.multipart;

import io.netty.handler.codec.http.HttpConstants;
import org.junit.Test;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class MemoryFileUploadTest {

    @Test
    public void testFilenameCannotContainIllegalCharacters() {
        byte[] illegalChars = {
                0x00,
                HttpConstants.CR,
                HttpConstants.LF,
                0x19,
                HttpConstants.DEL,
                HttpConstants.DOUBLE_QUOTE,
                HttpConstants.BACKSLASH
        };
        for (byte illegal : illegalChars) {
            assertIllegalFilename((char) illegal + "f");
            assertIllegalFilename("f" + (char) illegal + 'f');
            assertIllegalFilename("f" + (char) illegal);
        }
    }

    private static void assertIllegalFilename(String filename) {
        try {
            new MemoryFileUpload("f", filename, "plain/text", null, null, 0);
            fail("Expected IllegalArgumentException for filename: " + filename);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Illegal filename character"));
        }
    }
}
