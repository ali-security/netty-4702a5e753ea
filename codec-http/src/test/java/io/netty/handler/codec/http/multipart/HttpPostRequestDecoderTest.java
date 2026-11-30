/*
 * Copyright 2024 The Netty Project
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
import io.netty.handler.codec.http.DefaultHttpChunk;
import io.netty.handler.codec.http.DefaultHttpRequest;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpTransferEncoding;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.ErrorDataDecoderException;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.IncompatibleDataDecoderException;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.TooLongFormFieldException;
import io.netty.handler.codec.http.multipart.HttpPostRequestDecoder.TooManyFormFieldsException;
import io.netty.util.CharsetUtil;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class HttpPostRequestDecoderTest {

    private static HttpRequest newChunkedRequest() {
        HttpRequest req = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/");
        req.setTransferEncoding(HttpTransferEncoding.CHUNKED);
        return req;
    }

    @Test
    public void testTooManyFormFieldsPostStandardDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();

        HttpPostRequestDecoder decoder =
                new HttpPostRequestDecoder(req, HttpPostRequestDecoder.DEFAULT_MAX_FIELDS, -1);

        StringBuilder body = new StringBuilder();
        for (int i = 0; i <= HttpPostRequestDecoder.DEFAULT_MAX_FIELDS; i++) {
            body.append("k").append(i).append("=v&");
        }

        try {
            decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(body.toString().getBytes())));
            fail();
        } catch (ErrorDataDecoderException e) {
            assertEquals(TooManyFormFieldsException.class, e.getClass());
        }
    }

    @Test
    public void testStandardDecoderAcceptsUpToMaxFields() throws Exception {
        HttpRequest req = newChunkedRequest();

        HttpPostRequestDecoder decoder =
                new HttpPostRequestDecoder(req, HttpPostRequestDecoder.DEFAULT_MAX_FIELDS, -1);

        StringBuilder body = new StringBuilder();
        for (int i = 0; i < HttpPostRequestDecoder.DEFAULT_MAX_FIELDS; i++) {
            body.append("k").append(i).append("=v&");
        }

        decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(body.toString().getBytes())));
    }

    @Test
    public void testTooManyFormFieldsPostMultipartDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();
        req.addHeader("Content-Type", "multipart/form-data; boundary=be38b42a9ad2713f");

        HttpPostRequestDecoder decoder =
                new HttpPostRequestDecoder(req, HttpPostRequestDecoder.DEFAULT_MAX_FIELDS, -1);

        StringBuilder body = new StringBuilder();
        body.append("--be38b42a9ad2713f\r\n");
        for (int i = 0; i <= HttpPostRequestDecoder.DEFAULT_MAX_FIELDS; i++) {
            body.append("Content-Disposition: form-data; name=\"k").append(i).append("\"\r\n")
                .append("\r\n")
                .append("v").append(i).append("\r\n")
                .append("--be38b42a9ad2713f");
            if (i == HttpPostRequestDecoder.DEFAULT_MAX_FIELDS) {
                body.append("--\r\n");
            } else {
                body.append("\r\n");
            }
        }

        try {
            decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(body.toString().getBytes())));
            fail();
        } catch (ErrorDataDecoderException e) {
            assertEquals(TooManyFormFieldsException.class, e.getClass());
        }
    }

    @Test
    public void testTooLongFormFieldStandardDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();

        HttpPostRequestDecoder decoder =
                new HttpPostRequestDecoder(req, -1, HttpPostRequestDecoder.DEFAULT_MAX_BUFFERED_BYTES);

        try {
            decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(
                    new byte[HttpPostRequestDecoder.DEFAULT_MAX_BUFFERED_BYTES + 1])));
            fail();
        } catch (ErrorDataDecoderException e) {
            assertEquals(TooLongFormFieldException.class, e.getClass());
        }
    }

    @Test
    public void testFieldGreaterThanMaxBufferedBytesStandardDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();

        HttpPostRequestDecoder decoder = new HttpPostRequestDecoder(req, -1, 6);

        decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer("foo=bar".getBytes())));
    }

    @Test
    public void testTooLongFormFieldMultipartDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();
        req.addHeader("Content-Type", "multipart/form-data; boundary=be38b42a9ad2713f");

        HttpPostRequestDecoder decoder =
                new HttpPostRequestDecoder(req, -1, HttpPostRequestDecoder.DEFAULT_MAX_BUFFERED_BYTES);

        try {
            decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(
                    new byte[HttpPostRequestDecoder.DEFAULT_MAX_BUFFERED_BYTES + 1])));
            fail();
        } catch (ErrorDataDecoderException e) {
            assertEquals(TooLongFormFieldException.class, e.getClass());
        }
    }

    @Test
    public void testFieldGreaterThanMaxBufferedBytesMultipartDecoder() throws Exception {
        HttpRequest req = newChunkedRequest();
        req.addHeader("Content-Type", "multipart/form-data; boundary=be38b42a9ad2713f");

        byte[] bodyBytes = ("--be38b42a9ad2713f\r\n" +
                "Content-Disposition: form-data; name=\"title\"\r\n" +
                "Content-Length: 10\r\n" +
                "Content-Type: text/plain; charset=UTF-8\r\n" +
                "\r\n" +
                "bar-stream\r\n" +
                "--be38b42a9ad2713f--\r\n").getBytes();

        HttpPostRequestDecoder decoder = new HttpPostRequestDecoder(req, -1, bodyBytes.length - 1);

        decoder.offer(new DefaultHttpChunk(Unpooled.wrappedBuffer(bodyBytes)));
    }

    @Test(expected = IncompatibleDataDecoderException.class)
    public void testNonPostRequestRejected() throws Exception {
        HttpRequest req = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, "/");
        new HttpPostRequestDecoder(req);
    }

    // Multipart header lines are read one byte per char here, so a non-ASCII filename (the '÷' below)
    // reaches the decoder percent-encoded and is URL-decoded afterwards.
    @Test
    public void testDecodeMustCleanFilenameCharacters() throws Exception {
        assertEquals("dirfile  ÷.txt",
                decodeUploadFilename("\" dir\\file\u0000\u007F%C3%B7.txt \""));
    }

    @Test
    public void testDecodeMustCleanFilenamePercentEncodedCharacters() throws Exception {
        assertEquals("dirfile   ÷.txt",
                decodeUploadFilename("\"%20dir\\file%00%13%7F%C3%B7.txt%20\""));
    }

    @Test
    public void testDecodeMustCleanFilenamePercentEncodedCrLf() throws Exception {
        assertEquals("evil.txt  X-Injected yes",
                decodeUploadFilename("\"evil.txt%22%0D%0A%5CX-Injected%20yes%7F\""));
    }

    @Test
    public void testDecodeKeepsPercentEncodedSeparatorsInFilename() throws Exception {
        assertEquals("a,b;c=d.txt", decodeUploadFilename("\"a%2Cb%3Bc%3Dd.txt\""));
    }

    private static String decodeUploadFilename(String filenameParameter) throws Exception {
        final String boundary = "861fbeab-cd20-470c-9609-d40a0f704466";
        final String body =
                "--" + boundary + "\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=" + filenameParameter + "\r\n" +
                "Content-Type: text/plain\r\n" +
                "\r\n" +
                "x\r\n" +
                "--" + boundary + "--\r\n";

        HttpRequest req = new DefaultHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.POST, "/upload");
        req.setHeader(HttpHeaders.Names.CONTENT_TYPE, "multipart/form-data; boundary=" + boundary);
        req.setContent(Unpooled.copiedBuffer(body, CharsetUtil.UTF_8));

        HttpPostRequestDecoder decoder = new HttpPostRequestDecoder(new DefaultHttpDataFactory(false), req);
        try {
            FileUpload upload = (FileUpload) decoder.getBodyHttpData("file");
            return upload.getFilename();
        } finally {
            decoder.cleanFiles();
        }
    }
}
