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
package io.netty.handler.codec.http.multipart;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.DefaultHttpRequest;
import io.netty.handler.codec.http.HttpConstants;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.CharsetUtil;
import io.netty.util.internal.DetectionUtil;
import org.junit.Assume;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class DiskFileUploadTest {

    @Test
    public void testTemporaryFileNotReadableByOthers() throws Exception {
        DiskFileUpload upload = new DiskFileUpload("file", "secret.txt", "text/plain", null, null, 0);
        try {
            upload.setContent(Unpooled.copiedBuffer("secret", CharsetUtil.UTF_8));
            File file = upload.getFile();
            assertTrue(file.isFile());
            assertEquals("secret", upload.getString(CharsetUtil.UTF_8));
            assertNotReadableByOthers(file);
        } finally {
            upload.delete();
        }
    }

    @Test
    public void testTemporaryFileInBaseDirectoryNotReadableByOthers() throws Exception {
        File baseDirectory = new File(System.getProperty("java.io.tmpdir"), "netty-upload-" + System.nanoTime());
        assertTrue(baseDirectory.mkdir());
        String oldBaseDirectory = DiskFileUpload.baseDirectory;
        DiskFileUpload.baseDirectory = baseDirectory.getPath();
        DiskFileUpload upload = new DiskFileUpload("file", "secret.txt", "text/plain", null, null, 0);
        File file = null;
        try {
            upload.setContent(new ByteArrayInputStream("secret".getBytes(CharsetUtil.UTF_8.name())));
            file = upload.getFile();
            assertTrue(file.isFile());
            assertEquals(baseDirectory.getCanonicalFile(), file.getCanonicalFile().getParentFile());
            assertNotReadableByOthers(file);
        } finally {
            DiskFileUpload.baseDirectory = oldBaseDirectory;
            upload.delete();
            if (file != null) {
                file.delete();
            }
            baseDirectory.delete();
        }
    }

    @Test
    public void testAttributeTemporaryFileNotReadableByOthers() throws Exception {
        DiskAttribute attribute = new DiskAttribute("attribute");
        try {
            attribute.addContent(Unpooled.copiedBuffer("secret", CharsetUtil.UTF_8), true);
            File file = attribute.getFile();
            assertTrue(file.isFile());
            assertEquals("secret", attribute.getValue());
            assertNotReadableByOthers(file);
        } finally {
            attribute.delete();
        }
    }

    @Test
    public void testDecodedUploadNotReadableByOthers() throws Exception {
        final String boundary = "dLV9Wyq26L_-JQxk6ferf-RT153LhOO";
        final String body =
                "--" + boundary + "\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"secret.txt\"\r\n" +
                "Content-Type: text/plain\r\n" +
                "\r\n" +
                "secret\r\n" +
                "--" + boundary + "--\r\n";

        DefaultHttpRequest request = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/upload");
        request.setHeader(HttpHeaders.Names.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary);
        request.setContent(Unpooled.copiedBuffer(body, CharsetUtil.UTF_8));

        HttpPostRequestDecoder decoder = new HttpPostRequestDecoder(new DefaultHttpDataFactory(true), request);
        try {
            InterfaceHttpData data = decoder.getBodyHttpData("file");
            assertTrue(data instanceof DiskFileUpload);
            DiskFileUpload upload = (DiskFileUpload) data;
            assertEquals("secret", upload.getString(CharsetUtil.UTF_8));
            File file = upload.getFile();
            assertTrue(file.isFile());
            assertNotReadableByOthers(file);
        } finally {
            decoder.cleanFiles();
        }
    }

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
            new DiskFileUpload("f", filename, "plain/text", null, null, 0);
            fail("Expected IllegalArgumentException for filename: " + filename);
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Illegal filename character"));
        }
    }

    /**
     * Asserts that neither the group nor others are allowed to read the given file.
     * The POSIX permissions are looked up via the Java 7 API reflectively, as this code base targets Java 6.
     */
    private static void assertNotReadableByOthers(File file) throws Exception {
        Assume.assumeTrue(DetectionUtil.javaVersion() >= 7);
        Assume.assumeTrue(!DetectionUtil.isWindows());

        Class<?> filesClass = Class.forName("java.nio.file.Files");
        Class<?> pathClass = Class.forName("java.nio.file.Path");
        Object noLinkOptions = Array.newInstance(Class.forName("java.nio.file.LinkOption"), 0);
        Method getPosixFilePermissions = filesClass.getMethod(
                "getPosixFilePermissions", pathClass, noLinkOptions.getClass());
        Object path = File.class.getMethod("toPath").invoke(file);

        Set<String> permissions = new HashSet<String>();
        for (Object permission: (Set<?>) getPosixFilePermissions.invoke(null, path, noLinkOptions)) {
            permissions.add(permission.toString());
        }

        assertTrue(permissions.toString(), permissions.contains("OWNER_READ"));
        assertFalse(permissions.toString(), permissions.contains("GROUP_READ"));
        assertFalse(permissions.toString(), permissions.contains("OTHERS_READ"));
    }
}
