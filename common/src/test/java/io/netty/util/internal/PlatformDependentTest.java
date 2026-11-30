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
package io.netty.util.internal;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class PlatformDependentTest {

    private File directory;

    @Before
    public void setUp() {
        directory = new File(System.getProperty("java.io.tmpdir"), "netty-pd-" + System.nanoTime());
        assertTrue(directory.mkdir());
    }

    @After
    public void tearDown() {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File f: files) {
                f.delete();
            }
        }
        directory.delete();
    }

    @Test
    public void testCreateTempFileInDefaultDirectory() throws Exception {
        File file = PlatformDependent.createTempFile("netty-pd-", ".tmp", null);
        try {
            assertCreated(file, "netty-pd-", ".tmp");
            assertEquals(new File(System.getProperty("java.io.tmpdir")).getCanonicalFile(),
                    file.getCanonicalFile().getParentFile());
            assertNotReadableByOthers(file);
        } finally {
            file.delete();
        }
    }

    @Test
    public void testCreateTempFileInDirectory() throws Exception {
        File file = PlatformDependent.createTempFile("netty-pd-", ".tmp", directory);
        assertCreated(file, "netty-pd-", ".tmp");
        assertEquals(directory.getCanonicalFile(), file.getCanonicalFile().getParentFile());
        assertNotReadableByOthers(file);
    }

    @Test
    public void testCreateTempFileJava6InDefaultDirectory() throws Exception {
        // File.setReadable(false, ...) is not supported on Windows.
        Assume.assumeTrue(!DetectionUtil.isWindows());
        File file = PlatformDependent.createTempFile0("netty-pd-", ".tmp", null);
        try {
            assertCreated(file, "netty-pd-", ".tmp");
            assertNotReadableByOthers(file);
        } finally {
            file.delete();
        }
    }

    @Test
    public void testCreateTempFileJava6InDirectory() throws Exception {
        // File.setReadable(false, ...) is not supported on Windows.
        Assume.assumeTrue(!DetectionUtil.isWindows());
        File file = PlatformDependent.createTempFile0("netty-pd-", ".tmp", directory);
        assertCreated(file, "netty-pd-", ".tmp");
        assertEquals(directory.getCanonicalFile(), file.getCanonicalFile().getParentFile());
        assertNotReadableByOthers(file);
    }

    @Test(expected = IOException.class)
    public void testCreateTempFileInMissingDirectoryThrowsIOException() throws Exception {
        PlatformDependent.createTempFile("netty-pd-", ".tmp", new File(directory, "missing"));
    }

    private static void assertCreated(File file, String prefix, String suffix) {
        assertNotNull(file);
        assertTrue(file.isFile());
        assertEquals(0, file.length());
        assertTrue(file.getName().startsWith(prefix));
        assertTrue(file.getName().endsWith(suffix));
        assertTrue(file.canRead());
        assertTrue(file.canWrite());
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
