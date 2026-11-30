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

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Utility that provides operations whose implementation depends on the
 * current runtime environment, such as the Java version.
 */
public final class PlatformDependent {

    // java.nio.file.Files.createTempFile(String, String, FileAttribute...)
    private static final Method FILES_CREATE_TEMP_FILE;
    // java.nio.file.Files.createTempFile(Path, String, String, FileAttribute...)
    private static final Method FILES_CREATE_TEMP_FILE_IN_DIR;
    // java.io.File.toPath()
    private static final Method FILE_TO_PATH;
    // java.nio.file.Path.toFile()
    private static final Method PATH_TO_FILE;
    // new FileAttribute[0]
    private static final Object NO_FILE_ATTRIBUTES;

    static {
        Method createTempFile = null;
        Method createTempFileInDir = null;
        Method fileToPath = null;
        Method pathToFile = null;
        Object noFileAttributes = null;

        // java.nio.file is only available on Java 7+, and this class must stay loadable on Java 6,
        // so the Java 7 API is looked up reflectively.
        if (DetectionUtil.javaVersion() >= 7) {
            try {
                Class<?> filesClass = Class.forName("java.nio.file.Files");
                Class<?> pathClass = Class.forName("java.nio.file.Path");
                Class<?> fileAttributeClass = Class.forName("java.nio.file.attribute.FileAttribute");
                Object emptyAttributes = Array.newInstance(fileAttributeClass, 0);
                Class<?> fileAttributeArrayClass = emptyAttributes.getClass();

                Method m1 = filesClass.getMethod(
                        "createTempFile", String.class, String.class, fileAttributeArrayClass);
                Method m2 = filesClass.getMethod(
                        "createTempFile", pathClass, String.class, String.class, fileAttributeArrayClass);
                Method m3 = File.class.getMethod("toPath");
                Method m4 = pathClass.getMethod("toFile");

                createTempFile = m1;
                createTempFileInDir = m2;
                fileToPath = m3;
                pathToFile = m4;
                noFileAttributes = emptyAttributes;
            } catch (Throwable t) {
                // Java 7 API not usable - fall back to the Java 6 implementation.
            }
        }

        FILES_CREATE_TEMP_FILE = createTempFile;
        FILES_CREATE_TEMP_FILE_IN_DIR = createTempFileInDir;
        FILE_TO_PATH = fileToPath;
        PATH_TO_FILE = pathToFile;
        NO_FILE_ATTRIBUTES = noFileAttributes;
    }

    /**
     * Creates a new empty file in the specified directory, using the given prefix and suffix
     * strings to generate its name. Unlike {@link File#createTempFile(String, String, File)},
     * the file is only readable by its owner.
     *
     * @param prefix    the prefix string to be used in generating the file's name
     * @param suffix    the suffix string to be used in generating the file's name
     * @param directory the directory in which the file is to be created, or {@code null}
     *                  if the default temporary-file directory is to be used
     * @return the newly created file
     * @throws IOException if a file could not be created
     */
    public static File createTempFile(String prefix, String suffix, File directory) throws IOException {
        if (FILES_CREATE_TEMP_FILE != null) {
            try {
                Object path;
                if (directory == null) {
                    path = FILES_CREATE_TEMP_FILE.invoke(null, prefix, suffix, NO_FILE_ATTRIBUTES);
                } else {
                    Object dir = FILE_TO_PATH.invoke(directory);
                    path = FILES_CREATE_TEMP_FILE_IN_DIR.invoke(null, dir, prefix, suffix, NO_FILE_ATTRIBUTES);
                }
                return (File) PATH_TO_FILE.invoke(path);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException) {
                    throw (IOException) cause;
                }
                if (cause instanceof RuntimeException) {
                    throw (RuntimeException) cause;
                }
                if (cause instanceof Error) {
                    throw (Error) cause;
                }
                throw new IOException(cause);
            } catch (IllegalAccessException e) {
                // Should never happen as all the methods are public - fall back to the Java 6 implementation.
            }
        }
        return createTempFile0(prefix, suffix, directory);
    }

    /**
     * Java 6 implementation of {@link #createTempFile(String, String, File)} which creates the file via
     * {@link File#createTempFile(String, String, File)} and restricts its permissions afterwards.
     */
    static File createTempFile0(String prefix, String suffix, File directory) throws IOException {
        final File file;
        if (directory == null) {
            file = File.createTempFile(prefix, suffix);
        } else {
            file = File.createTempFile(prefix, suffix, directory);
        }

        // Try to adjust the perms, if this fails there is not much else we can do...
        if (!file.setReadable(false, false)) {
            throw new IOException("Failed to set permissions on temporary file " + file);
        }
        if (!file.setReadable(true, true)) {
            throw new IOException("Failed to set permissions on temporary file " + file);
        }
        return file;
    }

    private PlatformDependent() {
        // only static method supported
    }
}
