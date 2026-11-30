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

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.DecoderResult;
import io.netty.handler.codec.ReplayingDecoder;
import io.netty.handler.codec.TooLongFrameException;
import io.netty.util.internal.SystemPropertyUtil;

import java.util.BitSet;
import java.util.List;

/**
 * Decodes {@link ByteBuf}s into {@link HttpMessage}s and
 * {@link HttpChunk}s.
 *
 * <h3>Parameters that prevents excessive memory consumption</h3>
 * <table border="1">
 * <tr>
 * <th>Name</th><th>Meaning</th>
 * </tr>
 * <tr>
 * <td>{@code maxInitialLineLength}</td>
 * <td>The maximum length of the initial line
 *     (e.g. {@code "GET / HTTP/1.0"} or {@code "HTTP/1.0 200 OK"})
 *     If the length of the initial line exceeds this value, a
 *     {@link TooLongFrameException} will be raised.</td>
 * </tr>
 * <tr>
 * <td>{@code maxHeaderSize}</td>
 * <td>The maximum length of all headers.  If the sum of the length of each
 *     header exceeds this value, a {@link TooLongFrameException} will be raised.</td>
 * </tr>
 * <tr>
 * <td>{@code maxChunkSize}</td>
 * <td>The maximum length of the content or each chunk.  If the content length
 *     (or the length of each chunk) exceeds this value, the content or chunk
 *     will be split into multiple {@link HttpChunk}s whose length is
 *     {@code maxChunkSize} at maximum.</td>
 * </tr>
 * </table>
 *
 * <h3>Chunked Content</h3>
 *
 * If the content of an HTTP message is greater than {@code maxChunkSize} or
 * the transfer encoding of the HTTP message is 'chunked', this decoder
 * generates one {@link HttpMessage} instance and its following
 * {@link HttpChunk}s per single HTTP message to avoid excessive memory
 * consumption. For example, the following HTTP message:
 * <pre>
 * GET / HTTP/1.1
 * Transfer-Encoding: chunked
 *
 * 1a
 * abcdefghijklmnopqrstuvwxyz
 * 10
 * 1234567890abcdef
 * 0
 * Content-MD5: ...
 * <i>[blank line]</i>
 * </pre>
 * triggers {@link HttpRequestDecoder} to generate 4 objects:
 * <ol>
 * <li>An {@link HttpRequest} whose {@link HttpMessage#isChunked() chunked}
 *     property is {@code true},</li>
 * <li>The first {@link HttpChunk} whose content is {@code 'abcdefghijklmnopqrstuvwxyz'},</li>
 * <li>The second {@link HttpChunk} whose content is {@code '1234567890abcdef'}, and</li>
 * <li>An {@link HttpChunkTrailer} which marks the end of the content.</li>
 * </ol>
 *
 * If you prefer not to handle {@link HttpChunk}s by yourself for your
 * convenience, insert {@link HttpChunkAggregator} after this decoder in the
 * {@link ChannelPipeline}.  However, please note that your server might not
 * be as memory efficient as without the aggregator.
 *
 * <h3>Strict line parsing</h3>
 *
 * The RFC 9112 specification for the HTTP protocol says that the initial start-line, and the following header
 * field-lines, must be separated by a Carriage Return (CR) and Line Feed (LF) octet pair, but also offers that
 * implementations "MAY" accept just a Line Feed octet as a separator. Parsing leniencies can increase
 * compatibility with a wider range of implementations, but can also cause security vulnerabilities, when
 * multiple systems disagree on the meaning of leniently parsed messages.
 * <p>
 * By default this decoder enforces that start-, header field- and trailer field-lines are terminated by a CR LF
 * octet pair, and produces messages with failed {@link DecoderResult}s otherwise. Setting the
 * {@code io.netty.handler.codec.http.defaultStrictLineParsing} system property to {@code false} makes the
 * decoder accept lone LF octets as line separators for those lines again. Chunk-size lines and the delimiter
 * that follows each chunk's data must always be terminated by a CR LF octet pair.
 * When strict line parsing is enabled, only CR LF octets may precede the initial line, if any. When it is
 * disabled, any ISO control and whitespace characters prior to the initial line are ignored.
 * <p>
 * See <a href="https://datatracker.ietf.org/doc/html/rfc9112#name-message-format">RFC 9112 Section 2.1</a>,
 * <a href="https://datatracker.ietf.org/doc/html/rfc9112#section-2.2-6">RFC 9112 Section 2.2</a> and
 * <a href="https://datatracker.ietf.org/doc/html/rfc9112#name-chunked-transfer-coding">RFC 9112 Section 7.1</a>.
 *
 * <h3>Extensibility</h3>
 *
 * Please note that this decoder is designed to be extended to implement
 * a protocol derived from HTTP, such as
 * <a href="http://en.wikipedia.org/wiki/Real_Time_Streaming_Protocol">RTSP</a> and
 * <a href="http://en.wikipedia.org/wiki/Internet_Content_Adaptation_Protocol">ICAP</a>.
 * To implement the decoder of such a derived protocol, extend this class and
 * implement all abstract methods properly.
 * @apiviz.landmark
 */
public abstract class HttpMessageDecoder extends ReplayingDecoder<Object, HttpMessageDecoder.State> {

    private static final String PROP_DEFAULT_STRICT_LINE_PARSING =
            "io.netty.handler.codec.http.defaultStrictLineParsing";

    private static final String PROP_RFC9112_TRANSFER_ENCODING =
            "io.netty.handler.codec.http.rfc9112TransferEncoding";

    private static final String TRANSFER_ENCODING_NOT_ALLOWED =
            "The Transfer-Encoding header is only allowed in HTTP/1.1 or newer";

    private static final String CONTENT_LENGTH_NOT_ALLOWED =
            "Content-Length are not allowed in HTTP/1.1 messages that contains a Transfer-Encoding header.";

    private static final String FINAL_TRANSFER_CODING_NOT_CHUNKED =
            "The final transfer coding must be chunked for HTTP requests";

    private static final String CHUNKED_NOT_LAST =
            "chunked must be the last encoding present in the Transfer-Encoding header";

    private static final String CHUNKED_APPLIED_MORE_THAN_ONCE =
            "chunked transfer coding must not be applied more than once";

    private static final String INVALID_LINE_SEPARATOR =
            "HTTP start- and header field-lines must be terminated by a CR LF octet pair";

    private static final String INVALID_CHUNK_EXTENSION =
            "HTTP chunk header lines must be terminated by a CR LF octet pair";

    private static final String INVALID_CHUNK_TERMINATION =
            "Chunk data sections must be terminated by a CR LF octet pair";

    /*
     * States and octet classes used by checkChunkExtensions(String) to validate the chunk start line, that is
     * the chunk size and chunk extensions until the CR LF pair. See RFC 9112 section 7.1 and CVE-2026-33870
     * (GHSA-pwqr-wmgm-9rr8), a request smuggling attack through line breaks hidden in chunk extensions:
     *
     *   chunk          = chunk-size [ chunk-ext ] CRLF
     *                    chunk-data CRLF
     *   chunk-size     = 1*HEXDIG
     *   last-chunk     = 1*("0") [ chunk-ext ] CRLF
     *   chunk-ext      = *( BWS ";" BWS chunk-ext-name
     *                       [ BWS "=" BWS chunk-ext-val ] )
     *   chunk-ext-name = token
     *   chunk-ext-val  = token / quoted-string
     *   quoted-string  = DQUOTE *( qdtext / quoted-pair ) DQUOTE
     *   qdtext         = HTAB / SP / %x21 / %x23-5B / %x5D-7E / obs-text
     *   quoted-pair    = "\" ( HTAB / SP / VCHAR / obs-text )
     *   obs-text       = %x80-FF
     *   BWS            = *( SP / HTAB )
     *   VCHAR          = %x21-7E
     */
    private static final int CHUNK_LINE_SIZE = 0;
    private static final int CHUNK_LINE_EXT_NAME = 1;
    private static final int CHUNK_LINE_EXT_VAL_START = 2;
    private static final int CHUNK_LINE_EXT_VAL_QUOTED = 3;
    private static final int CHUNK_LINE_EXT_VAL_QUOTED_ESCAPE = 4;
    private static final int CHUNK_LINE_EXT_VAL_QUOTED_END = 5;
    private static final int CHUNK_LINE_EXT_VAL_TOKEN = 6;

    private static final BitSet CHUNK_SIZE_CHARS = new BitSet(256);
    private static final BitSet CHUNK_EXT_NAME_CHARS = new BitSet(256);
    private static final BitSet CHUNK_EXT_VAL_TOKEN_START_CHARS = new BitSet(256);
    private static final BitSet CHUNK_EXT_VAL_TOKEN_CHARS = new BitSet(256);
    private static final BitSet CHUNK_EXT_VAL_QDTEXT_CHARS = new BitSet(256);
    private static final BitSet CHUNK_EXT_VAL_QUOTED_PAIR_CHARS = new BitSet(256);

    static {
        final String delimiters = "(),/:<=>?@[\\]{}";

        setChunkLineChars(CHUNK_SIZE_CHARS, "0123456789abcdefABCDEF \t", true);

        CHUNK_EXT_NAME_CHARS.set(0x21, 0x7E + 1);
        setChunkLineChars(CHUNK_EXT_NAME_CHARS, " \t", true);
        setChunkLineChars(CHUNK_EXT_NAME_CHARS, delimiters, false);

        CHUNK_EXT_VAL_TOKEN_START_CHARS.set(0x21, 0x7E + 1);
        setChunkLineChars(CHUNK_EXT_VAL_TOKEN_START_CHARS, delimiters + '"', false);

        CHUNK_EXT_VAL_TOKEN_CHARS.set(0x21, 0x7E + 1);
        setChunkLineChars(CHUNK_EXT_VAL_TOKEN_CHARS, delimiters + ';', false);

        setChunkLineChars(CHUNK_EXT_VAL_QDTEXT_CHARS, "\t !", true);
        CHUNK_EXT_VAL_QDTEXT_CHARS.set(0x23, 0x5B + 1);
        CHUNK_EXT_VAL_QDTEXT_CHARS.set(0x5D, 0x7E + 1);
        CHUNK_EXT_VAL_QDTEXT_CHARS.set(0x80, 0xFF + 1);

        setChunkLineChars(CHUNK_EXT_VAL_QUOTED_PAIR_CHARS, "\t ", true);
        CHUNK_EXT_VAL_QUOTED_PAIR_CHARS.set(0x21, 0x7E + 1);
        CHUNK_EXT_VAL_QUOTED_PAIR_CHARS.set(0x80, 0xFF + 1);
    }

    private final int maxInitialLineLength;
    private final int maxHeaderSize;
    private final int maxChunkSize;
    private final boolean allowDuplicateContentLengths;
    // Whether start-, header field- and trailer field-lines must be terminated by CR LF (RFC 9112 Section 2.1).
    // Chunk-size lines and chunk delimiters are always parsed strictly.
    private final boolean strictLineParsing =
            SystemPropertyUtil.getBoolean(PROP_DEFAULT_STRICT_LINE_PARSING, true);
    // Whether the Transfer-Encoding header is handled as specified by RFC 9112 (the default), that is messages
    // with both Transfer-Encoding and Content-Length headers are rejected. When false, the RFC 7230 behavior of
    // removing the Content-Length header is restored. See handleTransferEncodingChunkedWithContentLength(..).
    private final boolean useRfc9112TransferEncoding =
            SystemPropertyUtil.getBoolean(PROP_RFC9112_TRANSFER_ENCODING, true);
    private HttpMessage message;
    private ByteBuf content;
    private long chunkSize;
    private int headerSize;
    private int contentRead;
    // Number of leading control/whitespace characters that have been skipped while looking for the
    // next initial line. Tracked across decode invocations to enforce the {@code maxInitialLineLength}
    // budget and prevent denial-of-service attacks that send an unbounded run of control characters
    // (see https://github.com/netty/netty/issues/10111).
    private int skippedControlChars;

    /**
     * The internal state of {@link HttpMessageDecoder}.
     * <em>Internal use only</em>.
     * @apiviz.exclude
     */
    protected enum State {
        SKIP_CONTROL_CHARS,
        READ_INITIAL,
        READ_HEADER,
        READ_VARIABLE_LENGTH_CONTENT,
        READ_VARIABLE_LENGTH_CONTENT_AS_CHUNKS,
        READ_FIXED_LENGTH_CONTENT,
        READ_FIXED_LENGTH_CONTENT_AS_CHUNKS,
        READ_CHUNK_SIZE,
        READ_CHUNKED_CONTENT,
        READ_CHUNKED_CONTENT_AS_CHUNKS,
        READ_CHUNK_DELIMITER,
        READ_CHUNK_FOOTER,
        BAD_MESSAGE
    }

    /**
     * Creates a new instance with the default
     * {@code maxInitialLineLength (4096}}, {@code maxHeaderSize (8192)}, and
     * {@code maxChunkSize (8192)}.
     */
    protected HttpMessageDecoder() {
        this(4096, 8192, 8192, false);
    }

    /**
     * Creates a new instance with the specified parameters.
     */
    protected HttpMessageDecoder(
            int maxInitialLineLength, int maxHeaderSize, int maxChunkSize) {
        this(maxInitialLineLength, maxHeaderSize, maxChunkSize, false);
    }

    /**
     * Creates a new instance with the specified parameters.
     */
    protected HttpMessageDecoder(
            int maxInitialLineLength, int maxHeaderSize, int maxChunkSize,
            boolean allowDuplicateContentLengths) {

        super(State.SKIP_CONTROL_CHARS);

        if (maxInitialLineLength <= 0) {
            throw new IllegalArgumentException(
                    "maxInitialLineLength must be a positive integer: " +
                    maxInitialLineLength);
        }
        if (maxHeaderSize <= 0) {
            throw new IllegalArgumentException(
                    "maxHeaderSize must be a positive integer: " +
                    maxHeaderSize);
        }
        if (maxChunkSize < 0) {
            throw new IllegalArgumentException(
                    "maxChunkSize must be a positive integer: " +
                    maxChunkSize);
        }
        this.maxInitialLineLength = maxInitialLineLength;
        this.maxHeaderSize = maxHeaderSize;
        this.maxChunkSize = maxChunkSize;
        this.allowDuplicateContentLengths = allowDuplicateContentLengths;
    }

    @Override
    public Object decode(ChannelHandlerContext ctx, ByteBuf buffer) throws Exception {
        switch (state()) {
        case SKIP_CONTROL_CHARS: {
            try {
                skipControlCharacters(buffer);
                checkpoint(State.READ_INITIAL);
            } catch (TooLongFrameException e) {
                // The leading run of control characters by itself already exceeds
                // maxInitialLineLength, surface as an invalid message instead of
                // letting the exception escape the pipeline.
                return invalidMessage(e);
            } catch (IllegalArgumentException e) {
                // A non CR LF control character precedes the initial line while strict line
                // parsing is enabled.
                return invalidMessage(e);
            } finally {
                checkpoint();
            }
        }
        case READ_INITIAL: try {
            String[] initialLine = splitInitialLine(
                    readLine(buffer, maxInitialLineLength, skippedControlChars,
                            strictLineParsing ? INVALID_LINE_SEPARATOR : null));
            if (initialLine.length < 3) {
                // Invalid initial line - ignore.
                skippedControlChars = 0;
                checkpoint(State.SKIP_CONTROL_CHARS);
                return null;
            }

            message = createMessage(initialLine);
            skippedControlChars = 0;
            checkpoint(State.READ_HEADER);
        } catch (Exception e) {
            return invalidMessage(e);
        }
        case READ_HEADER: try {
            State nextState = readHeaders(buffer);
            checkpoint(nextState);
            if (nextState == State.READ_CHUNK_SIZE) {
                // Chunked encoding - generate HttpMessage first.  HttpChunks will follow.
                return message;
            }
            if (nextState == State.SKIP_CONTROL_CHARS) {
                // No content is expected.
                return reset();
            }
            long contentLength = HttpHeaders.getContentLength(message, -1);
            if (contentLength == 0 || contentLength == -1 && isDecodingRequest()) {
                content = Unpooled.EMPTY_BUFFER;
                return reset();
            }

            switch (nextState) {
            case READ_FIXED_LENGTH_CONTENT:
                if (contentLength > maxChunkSize || HttpHeaders.is100ContinueExpected(message)) {
                    // Generate HttpMessage first.  HttpChunks will follow.
                    checkpoint(State.READ_FIXED_LENGTH_CONTENT_AS_CHUNKS);
                    message.setTransferEncoding(HttpTransferEncoding.STREAMED);
                    // chunkSize will be decreased as the READ_FIXED_LENGTH_CONTENT_AS_CHUNKS
                    // state reads data chunk by chunk.
                    chunkSize = HttpHeaders.getContentLength(message, -1);
                    return message;
                }
                break;
            case READ_VARIABLE_LENGTH_CONTENT:
                if (buffer.readableBytes() > maxChunkSize || HttpHeaders.is100ContinueExpected(message)) {
                    // Generate HttpMessage first.  HttpChunks will follow.
                    checkpoint(State.READ_VARIABLE_LENGTH_CONTENT_AS_CHUNKS);
                    message.setTransferEncoding(HttpTransferEncoding.STREAMED);
                    return message;
                }
                break;
            default:
                throw new IllegalStateException("Unexpected state: " + nextState);
            }
            // We return null here, this forces decode to be called again where we will decode the content
            return null;
        } catch (Exception e) {
            return invalidMessage(e);
        }
        case READ_VARIABLE_LENGTH_CONTENT: {
            int toRead = actualReadableBytes();
            if (toRead > maxChunkSize) {
                toRead = maxChunkSize;
            }

            if (message.getTransferEncoding() != HttpTransferEncoding.STREAMED) {
                message.setTransferEncoding(HttpTransferEncoding.STREAMED);
                return new Object[] { message, new DefaultHttpChunk(buffer.readBytes(toRead))};
            } else {
                return new DefaultHttpChunk(buffer.readBytes(toRead));
            }
        }
        case READ_VARIABLE_LENGTH_CONTENT_AS_CHUNKS: {
            // Keep reading data as a chunk until the end of connection is reached.
            int toRead = actualReadableBytes();
            if (toRead > maxChunkSize) {
                toRead = maxChunkSize;
            }
            HttpChunk chunk = new DefaultHttpChunk(buffer.readBytes(toRead));

            if (!buffer.readable()) {
                // Reached to the end of the connection.
                reset();
                if (!chunk.isLast()) {
                    // Append the last chunk.
                    return new Object[] { chunk, HttpChunk.LAST_CHUNK };
                }
            }
            return chunk;
        }
        case READ_FIXED_LENGTH_CONTENT: {
            return readFixedLengthContent(buffer);
        }
        case READ_FIXED_LENGTH_CONTENT_AS_CHUNKS: {
            assert chunkSize <= Integer.MAX_VALUE;
            int chunkSize = (int) this.chunkSize;
            int readLimit = actualReadableBytes();

            // Check if the buffer is readable first as we use the readable byte count
            // to create the HttpChunk. This is needed as otherwise we may end up with
            // create a HttpChunk instance that contains an empty buffer and so is
            // handled like it is the last HttpChunk.
            //
            // See https://github.com/netty/netty/issues/433
            if (readLimit == 0) {
                return null;
            }

            int toRead = chunkSize;
            if (toRead > maxChunkSize) {
                toRead = maxChunkSize;
            }
            if (toRead > readLimit) {
                toRead = readLimit;
            }
            HttpChunk chunk = new DefaultHttpChunk(buffer.readBytes(toRead));
            if (chunkSize > toRead) {
                chunkSize -= toRead;
            } else {
                chunkSize = 0;
            }
            this.chunkSize = chunkSize;

            if (chunkSize == 0) {
                // Read all content.
                reset();
                if (!chunk.isLast()) {
                    // Append the last chunk.
                    return new Object[] { chunk, HttpChunk.LAST_CHUNK };
                }
            }
            return chunk;
        }
        /**
         * everything else after this point takes care of reading chunked content. basically, read chunk size,
         * read chunk, read and ignore the CRLF and repeat until 0
         */
        case READ_CHUNK_SIZE: try {
            // Chunk-size lines must always be terminated by CR LF, otherwise a lone LF inside a chunk
            // extension could be interpreted differently by an intermediary (request smuggling).
            String line = readLine(buffer, maxInitialLineLength, 0, INVALID_CHUNK_EXTENSION);
            checkChunkExtensions(line);
            int chunkSize = getChunkSize(line);
            this.chunkSize = chunkSize;
            if (chunkSize == 0) {
                checkpoint(State.READ_CHUNK_FOOTER);
                return null;
            } else if (chunkSize > maxChunkSize) {
                // A chunk is too large. Split them into multiple chunks again.
                checkpoint(State.READ_CHUNKED_CONTENT_AS_CHUNKS);
            } else {
                checkpoint(State.READ_CHUNKED_CONTENT);
            }
        } catch (Exception e) {
            return invalidChunk(e);
        }
        case READ_CHUNKED_CONTENT: {
            assert chunkSize <= Integer.MAX_VALUE;
            HttpChunk chunk = new DefaultHttpChunk(buffer.readBytes((int) chunkSize));
            checkpoint(State.READ_CHUNK_DELIMITER);
            return chunk;
        }
        case READ_CHUNKED_CONTENT_AS_CHUNKS: {
            assert chunkSize <= Integer.MAX_VALUE;
            int chunkSize = (int) this.chunkSize;
            int readLimit = actualReadableBytes();

            // Check if the buffer is readable first as we use the readable byte count
            // to create the HttpChunk. This is needed as otherwise we may end up with
            // create a HttpChunk instance that contains an empty buffer and so is
            // handled like it is the last HttpChunk.
            //
            // See https://github.com/netty/netty/issues/433
            if (readLimit == 0) {
                return null;
            }

            int toRead = chunkSize;
            if (toRead > maxChunkSize) {
                toRead = maxChunkSize;
            }
            if (toRead > readLimit) {
                toRead = readLimit;
            }
            HttpChunk chunk = new DefaultHttpChunk(buffer.readBytes(toRead));
            if (chunkSize > toRead) {
                chunkSize -= toRead;
            } else {
                chunkSize = 0;
            }
            this.chunkSize = chunkSize;

            if (chunkSize == 0) {
                // Read all content.
                checkpoint(State.READ_CHUNK_DELIMITER);
            }

            if (!chunk.isLast()) {
                return chunk;
            }
        }
        case READ_CHUNK_DELIMITER: {
            // The chunk data must be followed by exactly one CR LF octet pair. Skipping over any other octets
            // (or accepting a lone LF) would let an intermediary and this decoder disagree on where the next
            // chunk starts (request smuggling).
            if (buffer.readByte() == HttpConstants.CR && buffer.readByte() == HttpConstants.LF) {
                checkpoint(State.READ_CHUNK_SIZE);
                return null;
            }
            return invalidChunk(new IllegalArgumentException(INVALID_CHUNK_TERMINATION));
        }
        case READ_CHUNK_FOOTER: try {
            HttpChunkTrailer trailer = readTrailingHeaders(buffer);
            if (maxChunkSize == 0) {
                // Chunked encoding disabled.
                return reset();
            } else {
                reset();
                // The last chunk, which is empty
                return trailer;
            }
        } catch (Exception e) {
            return invalidChunk(e);
        }
        case BAD_MESSAGE: {
            // Keep discarding until disconnection.
            buffer.skipBytes(actualReadableBytes());
            return null;
        }
        default: {
            throw new Error("Shouldn't reach here.");
        }
        }
    }

    protected boolean isContentAlwaysEmpty(HttpMessage msg) {
        if (msg instanceof HttpResponse) {
            HttpResponse res = (HttpResponse) msg;
            int code = res.getStatus().getCode();

            // Correctly handle return codes of 1xx.
            //
            // See:
            //     - http://www.w3.org/Protocols/rfc2616/rfc2616-sec4.html Section 4.4
            //     - https://github.com/netty/netty/issues/222
            if (code >= 100 && code < 200) {
                if (code == 101 && !res.containsHeader(HttpHeaders.Names.SEC_WEBSOCKET_ACCEPT)) {
                    // It's Hixie 76 websocket handshake response
                    return false;
                }
                return true;
            }

            switch (code) {
            case 204: case 205: case 304:
                return true;
            }
        }
        return false;
    }

    private Object reset() {
        HttpMessage message = this.message;
        ByteBuf content = this.content;

        if (content != null) {
            message.setContent(content);
            this.content = null;
        }
        this.message = null;

        skippedControlChars = 0;
        checkpoint(State.SKIP_CONTROL_CHARS);
        return message;
    }

    private HttpMessage invalidMessage(Exception cause) {
        checkpoint(State.BAD_MESSAGE);
        if (message != null) {
            message.setDecoderResult(DecoderResult.partialFailure(cause));
        } else {
            message = createInvalidMessage();
            message.setDecoderResult(DecoderResult.failure(cause));
        }
        return message;
    }

    private HttpChunk invalidChunk(Exception cause) {
        checkpoint(State.BAD_MESSAGE);
        HttpChunk chunk = new DefaultHttpChunk(Unpooled.EMPTY_BUFFER);
        chunk.setDecoderResult(DecoderResult.failure(cause));
        return chunk;
    }

    private void skipControlCharacters(ByteBuf buffer) {
        for (;;) {
            char c = (char) buffer.readUnsignedByte();
            if (strictLineParsing) {
                // Only empty lines (CR LF) may precede the initial line (RFC 9112 Section 2.2). Silently skipping
                // any other control octet would let an intermediary and this decoder disagree on where the
                // message starts (request smuggling, CVE-2026-50020).
                if (c != HttpConstants.CR && c != HttpConstants.LF) {
                    buffer.readerIndex(buffer.readerIndex() - 1);
                    if (Character.isISOControl(c)) {
                        throw new IllegalArgumentException(
                                "Only CR LF octets may precede the initial line, but received 0x" +
                                Integer.toHexString(c));
                    }
                    break;
                }
            } else if (!Character.isISOControl(c) &&
                !Character.isWhitespace(c)) {
                buffer.readerIndex(buffer.readerIndex() - 1);
                break;
            }
            // Count the skipped char against the initial line budget so that an
            // unbounded run of control characters cannot keep the decoder busy
            // forever. See https://github.com/netty/netty/issues/10111.
            if (++skippedControlChars > maxInitialLineLength) {
                throw new TooLongFrameException(
                        "An HTTP line is larger than " + maxInitialLineLength + " bytes.");
            }
        }
    }

    private Object readFixedLengthContent(ByteBuf buffer) {
        //we have a content-length so we just read the correct number of bytes
        long length = HttpHeaders.getContentLength(message, -1);
        assert length <= Integer.MAX_VALUE;
        int toRead = (int) length - contentRead;
        if (toRead > actualReadableBytes()) {
            toRead = actualReadableBytes();
        }
        contentRead += toRead;
        if (length < contentRead) {
            if (message.getTransferEncoding() != HttpTransferEncoding.STREAMED) {
                message.setTransferEncoding(HttpTransferEncoding.STREAMED);
                return new Object[] {message, new DefaultHttpChunk(read(buffer, toRead))};
            } else {
                return new DefaultHttpChunk(read(buffer, toRead));
            }
        }
        if (content == null) {
            content = read(buffer, (int) length);
        } else {
            content.writeBytes(buffer.readBytes((int) length));
        }
        return reset();
    }

    /**
     * Try to do an optimized "read" of len from the given {@link ByteBuf}.
     *
     * This is part of #412 to safe byte copies
     *
     */
    private ByteBuf read(ByteBuf buffer, int len) {
        ByteBuf internal = internalBuffer();
        if (internal.readableBytes() >= len) {
            int index = internal.readerIndex();
            ByteBuf buf = internal.slice(index, len);

            // update the readerindex so an the next read its on the correct position
            buffer.readerIndex(index + len);
            return buf;
        } else {
            return buffer.readBytes(len);
        }
    }

    private State readHeaders(ByteBuf buffer) {
        headerSize = 0;
        final HttpMessage message = this.message;
        String line = readHeader(buffer);
        String name = null;
        String value = null;
        if (!line.isEmpty()) {
            message.clearHeaders();
            do {
                char firstChar = line.charAt(0);
                if (name != null && (firstChar == ' ' || firstChar == '\t')) {
                    value = value + ' ' + line.trim();
                } else {
                    if (name != null) {
                        message.addHeader(name, value);
                    }
                    String[] header = splitHeader(line);
                    name = header[0];
                    value = header[1];
                }

                line = readHeader(buffer);
            } while (!line.isEmpty());

            // Add the last header.
            if (name != null) {
                message.addHeader(name, value);
            }
        }

        State nextState;

        List<String> contentLengthHeaders = message.getHeaders(HttpHeaders.Names.CONTENT_LENGTH);
        if (!contentLengthHeaders.isEmpty()) {
            HttpVersion version = message.getProtocolVersion();
            boolean isHttp10OrEarlier = version.getMajorVersion() < 1 || (version.getMajorVersion() == 1
                    && version.getMinorVersion() == 0);
            // Guard against multiple Content-Length headers as stated in
            // https://tools.ietf.org/html/rfc7230#section-3.3.2:
            long contentLength = HttpCodecUtil.normalizeAndGetContentLength(contentLengthHeaders,
                    isHttp10OrEarlier, allowDuplicateContentLengths);
            if (contentLength != -1) {
                message.setHeader(HttpHeaders.Names.CONTENT_LENGTH, contentLength);
            }
        }

        if (isContentAlwaysEmpty(message)) {
            message.setTransferEncoding(HttpTransferEncoding.SINGLE);
            return State.SKIP_CONTROL_CHARS;
        }
        List<String> transferEncodingFields = message.getHeaders(HttpHeaders.Names.TRANSFER_ENCODING);
        boolean hasTransferEncoding = !transferEncodingFields.isEmpty();
        if (hasTransferEncoding &&
                !HttpVersion.HTTP_1_1.equals(message.getProtocolVersion()) &&
                useRfc9112TransferEncoding) {
            // The Transfer-Encoding header is not permitted at all with HTTP protocols older than 1.1,
            // and such requests must be rejected.
            // See https://www.rfc-editor.org/rfc/rfc9112.html#section-6.1
            throw new IllegalArgumentException(TRANSFER_ENCODING_NOT_ALLOWED);
        }
        // The 'chunked' transfer coding may appear anywhere in a comma-separated Transfer-Encoding
        // field list, so it must be looked up per coding rather than by comparing whole field values.
        boolean isTransferEncodingChunked = containsChunkedTransferCoding(transferEncodingFields);
        // Unlike responses, requests without a final chunked coding cannot use connection close for framing.
        // See https://datatracker.ietf.org/doc/html/rfc9112#section-6.3-4
        if (hasTransferEncoding && !isTransferEncodingChunked && isDecodingRequest()) {
            throw new IllegalArgumentException(FINAL_TRANSFER_CODING_NOT_CHUNKED);
        }
        if (isTransferEncodingChunked) {
            // The "chunked must be the last encoding" rule (RFC 9112 6.1) is not specific to
            // HTTP/1.1 -- it applies to any message that carries a Transfer-Encoding header at
            // all. This validation must not be gated on the protocol version, since a decoder
            // created while the io.netty.handler.codec.http.rfc9112TransferEncoding system property
            // is set to false can still reach this point for HTTP/1.0 and other non-1.1 messages.
            // See https://datatracker.ietf.org/doc/html/rfc9112#name-message-body-length
            if (!isLastTransferEncodingChunked(transferEncodingFields)) {
                throw new IllegalArgumentException(CHUNKED_NOT_LAST);
            }
            if (!contentLengthHeaders.isEmpty() && HttpVersion.HTTP_1_1.equals(message.getProtocolVersion())) {
                handleTransferEncodingChunkedWithContentLength(message);
            }
            boolean chunkedFieldPresent = HttpCodecUtil.isTransferEncodingChunked(message);
            message.setTransferEncoding(HttpTransferEncoding.CHUNKED);
            if (!chunkedFieldPresent) {
                // setTransferEncoding() only recognizes a field that is exactly 'chunked' and appends
                // another 'chunked' coding otherwise (e.g. after "gzip, chunked"), so that the message
                // would claim 'chunked' was applied twice: keep the codings as they were received.
                message.setHeader(HttpHeaders.Names.TRANSFER_ENCODING, transferEncodingFields);
            }
            nextState = State.READ_CHUNK_SIZE;
        } else if (HttpHeaders.getContentLength(message, -1) >= 0) {
            nextState = State.READ_FIXED_LENGTH_CONTENT;
        } else {
            nextState = State.READ_VARIABLE_LENGTH_CONTENT;
        }
        return nextState;
    }

    private static boolean containsChunkedTransferCoding(List<String> transferEncodingFields) {
        for (String value: transferEncodingFields) {
            int start = 0;
            for (;;) {
                int comma = value.indexOf(',', start);
                int end = comma == -1 ? value.length() : comma;
                if (value.substring(start, end).trim().equalsIgnoreCase(HttpHeaders.Values.CHUNKED)) {
                    return true;
                }
                if (comma == -1) {
                    break;
                }
                start = comma + 1;
            }
        }
        return false;
    }

    private static boolean isLastTransferEncodingChunked(List<String> transferEncodingFields) {
        boolean chunkedSeen = false;
        boolean lastChunked = false;
        int chunkedLength = HttpHeaders.Values.CHUNKED.length();
        for (String value: transferEncodingFields) {
            int start = 0;
            while (start <= value.length()) {
                int comma = value.indexOf(',', start);
                int end = comma == -1 ? value.length() : comma;
                while (start < end && (value.charAt(start) == ' ' || value.charAt(start) == '\t')) {
                    ++start;
                }
                while (end > start && (value.charAt(end - 1) == ' ' || value.charAt(end - 1) == '\t')) {
                    --end;
                }
                if (start < end) {
                    lastChunked = end - start == chunkedLength &&
                            HttpHeaders.Values.CHUNKED.regionMatches(true, 0, value, start, chunkedLength);
                    if (lastChunked) {
                        if (chunkedSeen) {
                            throw new IllegalArgumentException(CHUNKED_APPLIED_MORE_THAN_ONCE);
                        }
                        chunkedSeen = true;
                    }
                }
                if (comma == -1) {
                    break;
                }
                start = comma + 1;
            }
        }
        return lastChunked;
    }

    /**
     * Invoked when a message with both a "Transfer-Encoding: chunked" and a "Content-Length" header field is detected.
     * The default behavior is to reject the message by throwing an {@link IllegalArgumentException}, which produces
     * a message with a failed {@link DecoderResult}, but this method could be overridden to change the behavior
     * (to, e.g., remove the {@code Content-Length} header value).
     * <p>
     * See: <a href="https://www.rfc-editor.org/rfc/rfc9112.html#section-6.1-15">RFC 9112, Section 6.1-15</a>.
     * <pre>
     *     A server MAY reject a request that contains both Content-Length and Transfer-Encoding
     *     or process such a request in accordance with the Transfer-Encoding alone.
     *     Regardless, the server MUST close the connection after responding to such a request
     *     to avoid the potential attacks.
     * </pre>
     * Since Netty itself cannot track the request/response pairing, it cannot guarantee that the connection is closed
     * immediately after the response is sent. As such, it is safer to immediately reject the request.
     * <p>
     * <strong>Note:</strong> RFC 7230 (the previous HTTP/1.1 RFC) allowed the {@code Content-Length} header to simply
     * be ignored, in the presence of a {@code Transfer-Encoding} header, but this practice is now obsolete
     * and considered unsafe.
     * The RFC 7230 behavior can be restored in the following ways:
     * <ul>
     *     <li>
     *         Process-wide, by setting the {@code io.netty.handler.codec.http.rfc9112TransferEncoding} system
     *         property to {@code false}. The {@code Content-Length} header is then removed, and the
     *         {@code Connection: close} header is set on requests.
     *     </li>
     *     <li>
     *         Hard-coded for a specific decoder, by overriding this method with an implementation like the following:
     *         <pre>
     * &#64;Override
     * protected void handleTransferEncodingChunkedWithContentLength(HttpMessage message) {
     *     message.removeHeader(HttpHeaders.Names.CONTENT_LENGTH);
     * }
     *         </pre>
     *     </li>
     * </ul>
     * <p>
     * <strong>Note:</strong> This method is only called for {@code HTTP/1.1} messages. Under the default
     * configuration, earlier HTTP protocol versions carrying a {@code Transfer-Encoding} header are rejected before
     * reaching this point. However, if the {@code io.netty.handler.codec.http.rfc9112TransferEncoding} system
     * property is set to {@code false} (see above), that rejection does not happen: a non-{@code HTTP/1.1} message
     * can then carry {@code Transfer-Encoding} without being rejected for it, though this method specifically
     * remains {@code HTTP/1.1}-only and is not invoked for such messages.
     */
    protected void handleTransferEncodingChunkedWithContentLength(HttpMessage message) {
        if (useRfc9112TransferEncoding) {
            throw new IllegalArgumentException(CONTENT_LENGTH_NOT_ALLOWED);
        } else {
            message.removeHeader(HttpHeaders.Names.CONTENT_LENGTH);
            if (isDecodingRequest()) {
                HttpHeaders.setKeepAlive(message, false);
            }
        }
    }

    private HttpChunkTrailer readTrailingHeaders(ByteBuf buffer) {
        headerSize = 0;
        String line = readHeader(buffer);
        String lastHeader = null;
        if (!line.isEmpty()) {
            HttpChunkTrailer trailer = new DefaultHttpChunkTrailer();
            do {
                char firstChar = line.charAt(0);
                if (lastHeader != null && (firstChar == ' ' || firstChar == '\t')) {
                    List<String> current = trailer.getHeaders(lastHeader);
                    if (!current.isEmpty()) {
                        int lastPos = current.size() - 1;
                        String newString = current.get(lastPos) + line.trim();
                        current.set(lastPos, newString);
                    } else {
                        // Content-Length, Transfer-Encoding, or Trailer
                    }
                } else {
                    String[] header = splitHeader(line);
                    String name = header[0];
                    if (!name.equalsIgnoreCase(HttpHeaders.Names.CONTENT_LENGTH) &&
                        !name.equalsIgnoreCase(HttpHeaders.Names.TRANSFER_ENCODING) &&
                        !name.equalsIgnoreCase(HttpHeaders.Names.TRAILER)) {
                        trailer.addHeader(name, header[1]);
                    }
                    lastHeader = name;
                }

                line = readHeader(buffer);
            } while (!line.isEmpty());

            return trailer;
        }

        return HttpChunk.LAST_CHUNK;
    }

    private String readHeader(ByteBuf buffer) {
        StringBuilder sb = new StringBuilder(64);
        int headerSize = this.headerSize;

        loop:
        for (;;) {
            char nextByte = (char) buffer.readByte();
            headerSize ++;

            switch (nextByte) {
            case HttpConstants.CR:
                nextByte = (char) buffer.readByte();
                headerSize ++;
                if (nextByte == HttpConstants.LF) {
                    break loop;
                }
                if (strictLineParsing) {
                    throw new IllegalArgumentException(INVALID_LINE_SEPARATOR);
                }
                break;
            case HttpConstants.LF:
                if (strictLineParsing) {
                    throw new IllegalArgumentException(INVALID_LINE_SEPARATOR);
                }
                break loop;
            }

            // Abort decoding if the header part is too large.
            if (headerSize >= maxHeaderSize) {
                // TODO: Respond with Bad Request and discard the traffic
                //    or close the connection.
                //       No need to notify the upstream handlers - just log.
                //       If decoding a response, just throw an exception.
                throw new TooLongFrameException(
                        "HTTP header is larger than " +
                        maxHeaderSize + " bytes.");
            }

            sb.append(nextByte);
        }

        this.headerSize = headerSize;
        return sb.toString();
    }

    protected abstract boolean isDecodingRequest();
    protected abstract HttpMessage createMessage(String[] initialLine) throws Exception;
    protected abstract HttpMessage createInvalidMessage();

    /**
     * Parses the chunk size of a chunk start line strictly: the line must start with the hexadecimal chunk
     * size, which may only be followed by optional bad whitespace (SP / HTAB) and a ';' starting the chunk
     * extensions. Leading whitespace, whitespace or other tokens after the chunk size and control characters
     * are rejected instead of being truncated, which would otherwise enable request smuggling.
     * See CVE-2026-93566 and CVE-2026-93574.
     */
    private static int getChunkSize(String hex) {
        final int length = hex.length();
        if (length == 0) { // Empty case - not allowed
            throw new NumberFormatException("Empty chunk size");
        }
        long result = 0;
        for (int i = 0; i < length; i ++) {
            final int digit = decodeHexNibble(hex.charAt(i));
            if (digit == -1) {
                // Uncommon path:
                // We must either hit the end of the chunk start line (implicit CRLF from the line reader),
                // or a ';' character for chunk-extensions, or the "bad whitespace" allowed to precede ';'.
                char c = hex.charAt(i);
                int j = 0;
                while (c == HttpConstants.SP || c == HttpConstants.HT) { // Skip BWS
                    int index = i + (++ j);
                    if (index >= length) {
                        throw new NumberFormatException("Invalid chunk size; expected extensions");
                    }
                    c = hex.charAt(index);
                }
                if (c == ';') {
                    if (i == 0) { // Empty case - not allowed
                        throw new NumberFormatException("Empty chunk size");
                    }
                    return (int) result;
                }
                // non-hex char fail-fast path
                throw new NumberFormatException("Invalid character in chunk size");
            }
            result *= 16;
            result += digit;
            if (result > Integer.MAX_VALUE) {
                throw new NumberFormatException("Chunk size overflow: " + result);
            }
        }
        return (int) result;
    }

    /**
     * Decodes a single ASCII hexadecimal digit, returning {@code -1} for any other character.
     * Unlike {@link Character#digit(char, int)} this does not accept non-ASCII digits.
     */
    private static int decodeHexNibble(final char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    /**
     * Validates the chunk extensions of a chunk start line against the grammar of RFC 9112 section 7.1, so
     * that a line break hidden in a chunk extension (for example an unterminated quoted-string whose closing
     * quote only follows the CR LF pair), or any other control character, is rejected instead of being
     * interpreted differently than by other HTTP implementations. See CVE-2026-33870 (GHSA-pwqr-wmgm-9rr8).
     *
     * @throws NumberFormatException if the chunk size before the chunk extensions is invalid
     * @throws IllegalArgumentException if the chunk extensions are invalid
     */
    private static void checkChunkExtensions(String line) {
        if (line.indexOf(';') == -1) {
            return;
        }
        int state = CHUNK_LINE_SIZE;
        for (int i = 0; i < line.length(); i ++) {
            // readLine() stores every octet as a (sign-extended) char, so this restores the octet.
            state = nextChunkLineState(state, line.charAt(i) & 0xFF);
        }
        switch (state) {
        case CHUNK_LINE_EXT_VAL_START:
        case CHUNK_LINE_EXT_VAL_QUOTED:
        case CHUNK_LINE_EXT_VAL_QUOTED_ESCAPE:
            throw new IllegalArgumentException("Invalid chunk extension");
        }
    }

    private static int nextChunkLineState(int state, int octet) {
        switch (state) {
        case CHUNK_LINE_SIZE:
            if (CHUNK_SIZE_CHARS.get(octet)) {
                return CHUNK_LINE_SIZE;
            }
            if (octet == ';') {
                return CHUNK_LINE_EXT_NAME;
            }
            throw new NumberFormatException("Invalid chunk size");
        case CHUNK_LINE_EXT_NAME:
            if (CHUNK_EXT_NAME_CHARS.get(octet)) {
                return CHUNK_LINE_EXT_NAME;
            }
            if (octet == '=') {
                return CHUNK_LINE_EXT_VAL_START;
            }
            break;
        case CHUNK_LINE_EXT_VAL_START:
            if (octet == ' ' || octet == '\t') {
                return CHUNK_LINE_EXT_VAL_START;
            }
            if (octet == '"') {
                return CHUNK_LINE_EXT_VAL_QUOTED;
            }
            if (CHUNK_EXT_VAL_TOKEN_START_CHARS.get(octet)) {
                return CHUNK_LINE_EXT_VAL_TOKEN;
            }
            break;
        case CHUNK_LINE_EXT_VAL_QUOTED:
            if (octet == '\\') {
                return CHUNK_LINE_EXT_VAL_QUOTED_ESCAPE;
            }
            if (octet == '"') {
                return CHUNK_LINE_EXT_VAL_QUOTED_END;
            }
            if (CHUNK_EXT_VAL_QDTEXT_CHARS.get(octet)) {
                return CHUNK_LINE_EXT_VAL_QUOTED;
            }
            break;
        case CHUNK_LINE_EXT_VAL_QUOTED_ESCAPE:
            if (CHUNK_EXT_VAL_QUOTED_PAIR_CHARS.get(octet)) {
                return CHUNK_LINE_EXT_VAL_QUOTED;
            }
            break;
        case CHUNK_LINE_EXT_VAL_QUOTED_END:
            if (octet == ' ' || octet == '\t') {
                return CHUNK_LINE_EXT_VAL_QUOTED_END;
            }
            if (octet == ';') {
                return CHUNK_LINE_EXT_NAME;
            }
            break;
        case CHUNK_LINE_EXT_VAL_TOKEN:
            if (CHUNK_EXT_VAL_TOKEN_CHARS.get(octet)) {
                return CHUNK_LINE_EXT_VAL_TOKEN;
            }
            if (octet == ';') {
                return CHUNK_LINE_EXT_NAME;
            }
            break;
        default:
            throw new Error("Shouldn't reach here.");
        }
        throw new IllegalArgumentException("Invalid chunk extension");
    }

    private static void setChunkLineChars(BitSet set, String chars, boolean value) {
        for (int i = 0; i < chars.length(); i ++) {
            set.set(chars.charAt(i), value);
        }
    }

    /**
     * Reads a single CRLF/LF-terminated line from {@code buffer}, enforcing that the total number
     * of consumed bytes (including the {@code initialLength} already accounted for by the caller)
     * does not exceed {@code maxLineLength}. The {@code initialLength} hook is used by the initial
     * line decoder so that any leading control characters skipped by
     * {@link #skipControlCharacters(ByteBuf)} share the same budget as the initial line itself.
     * <p>
     * When {@code invalidLineSeparatorMessage} is not {@code null}, the line must be terminated by a
     * CR LF octet pair: a lone LF, or a CR that is not followed by LF, is rejected with an
     * {@link IllegalArgumentException} carrying that message. When it is {@code null}, a lone LF is
     * accepted as the line terminator.
     */
    private static String readLine(
            ByteBuf buffer, int maxLineLength, int initialLength, String invalidLineSeparatorMessage) {
        StringBuilder sb = new StringBuilder(64);
        int lineLength = initialLength;
        while (true) {
            byte nextByte = buffer.readByte();
            if (nextByte == HttpConstants.CR) {
                nextByte = buffer.readByte();
                if (nextByte == HttpConstants.LF) {
                    return sb.toString();
                }
                if (invalidLineSeparatorMessage != null) {
                    throw new IllegalArgumentException(invalidLineSeparatorMessage);
                }
            } else if (nextByte == HttpConstants.LF) {
                if (invalidLineSeparatorMessage != null) {
                    throw new IllegalArgumentException(invalidLineSeparatorMessage);
                }
                return sb.toString();
            } else {
                if (lineLength >= maxLineLength) {
                    // TODO: Respond with Bad Request and discard the traffic
                    //    or close the connection.
                    //       No need to notify the upstream handlers - just log.
                    //       If decoding a response, just throw an exception.
                    throw new TooLongFrameException(
                            "An HTTP line is larger than " + maxLineLength +
                            " bytes.");
                }
                lineLength ++;
                sb.append((char) nextByte);
            }
        }
    }

    private static String[] splitInitialLine(String sb) {
        int aStart;
        int aEnd;
        int bStart;
        int bEnd;
        int cStart;
        int cEnd;

        aStart = findNonWhitespace(sb, 0);
        aEnd = findWhitespace(sb, aStart);

        bStart = findNonWhitespace(sb, aEnd);
        bEnd = findWhitespace(sb, bStart);

        cStart = findNonWhitespace(sb, bEnd);
        cEnd = findEndOfString(sb);

        return new String[] {
                sb.substring(aStart, aEnd),
                sb.substring(bStart, bEnd),
                cStart < cEnd? sb.substring(cStart, cEnd) : "" };
    }

    private String[] splitHeader(String sb) {
        final int length = sb.length();
        int nameStart;
        int nameEnd;
        int colonEnd;
        int valueStart;
        int valueEnd;

        nameStart = findNonWhitespace(sb, 0);
        for (nameEnd = nameStart; nameEnd < length; nameEnd ++) {
            char ch = sb.charAt(nameEnd);
            // https://tools.ietf.org/html/rfc7230#section-3.2.4
            //
            // No whitespace is allowed between the header field-name and colon. In
            // the past, differences in the handling of such whitespace have led to
            // security vulnerabilities in request routing and response handling. A
            // server MUST reject any received request message that contains
            // whitespace between a header field-name and colon with a response code
            // of 400 (Bad Request). A proxy MUST remove any such whitespace from a
            // response message before forwarding the message downstream.
            if (ch == ':' ||
                    // In case of decoding a request we will just continue processing and header validation
                    // is done in the HttpHeaders implementation.
                    //
                    // In the case of decoding a response we will "skip" the whitespace.
                    (!isDecodingRequest() && Character.isWhitespace(ch))) {
                break;
            }
        }

        if (nameEnd == length) {
            // There was no colon present at all.
            throw new IllegalArgumentException("No colon found");
        }

        for (colonEnd = nameEnd; colonEnd < length; colonEnd ++) {
            char ch = sb.charAt(colonEnd);
            if (ch == ':') {
                colonEnd ++;
                break;
            } else if (!isOWS(ch)) {
                // Only OWS (SP / HTAB) is allowed between the header name
                // and the colon. See GHSA-wx5j-54mm-rqqq and RFC 7230 3.2.4.
                throw new IllegalArgumentException(
                        "Invalid separator, only a single space or horizontal tab allowed," +
                        " but received a '" + ch + "' (0x" + Integer.toHexString(ch) + ")");
            }
        }

        valueStart = findNonWhitespace(sb, colonEnd);
        if (valueStart == length) {
            return new String[] {
                    sb.substring(nameStart, nameEnd),
                    ""
            };
        }

        valueEnd = findEndOfString(sb);
        return new String[] {
                sb.substring(nameStart, nameEnd),
                sb.substring(valueStart, valueEnd)
        };
    }

    private static int findNonWhitespace(String sb, int offset) {
        for (int result = offset; result < sb.length(); result ++) {
            char c = sb.charAt(result);
            if (!Character.isWhitespace(c)) {
                return result;
            } else if (!isOWS(c)) {
                // Only OWS (SP / HTAB) is allowed around a header name.
                // See GHSA-wx5j-54mm-rqqq and RFC 7230 section 3.2.3.
                throw new IllegalArgumentException(
                        "Invalid separator, only a single space or horizontal tab allowed," +
                        " but received a '" + c + "' (0x" + Integer.toHexString(c) + ")");
            }
        }
        return sb.length();
    }

    private static boolean isOWS(char c) {
        return c == ' ' || c == 0x09;
    }

    private static int findWhitespace(String sb, int offset) {
        int result;
        for (result = offset; result < sb.length(); result ++) {
            if (Character.isWhitespace(sb.charAt(result))) {
                break;
            }
        }
        return result;
    }

    private static int findEndOfString(String sb) {
        int result;
        for (result = sb.length(); result > 0; result --) {
            if (!Character.isWhitespace(sb.charAt(result - 1))) {
                break;
            }
        }
        return result;
    }
}
