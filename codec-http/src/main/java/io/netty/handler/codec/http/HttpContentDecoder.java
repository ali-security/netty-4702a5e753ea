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
import io.netty.channel.ChannelHandlerUtil;
import io.netty.channel.ChannelInboundByteHandlerAdapter;
import io.netty.channel.embedded.EmbeddedByteChannel;
import io.netty.handler.codec.MessageToMessageDecoder;

import java.util.List;

/**
 * Decodes the content of the received {@link HttpRequest} and {@link HttpChunk}.
 * The original content is replaced with the new content decoded by the
 * {@link DecoderEmbedder}, which is created by {@link #newContentDecoder(String)}.
 * Once decoding is finished, the value of the <tt>'Content-Encoding'</tt>
 * header is set to the target content encoding, as returned by {@link #getTargetContentEncoding(String)}.
 * Also, the <tt>'Content-Length'</tt> header is updated to the length of the
 * decoded content.  If the content encoding of the original is not supported
 * by the decoder, {@link #newContentDecoder(String)} should return {@code null}
 * so that no decoding occurs (i.e. pass-through).
 * <p>
 * Please note that this is an abstract class.  You have to extend this class
 * and implement {@link #newContentDecoder(String)} properly to make this class
 * functional.  For example, refer to the source code of {@link HttpContentDecompressor}.
 * <p>
 * This handler must be placed after {@link HttpMessageDecoder} in the pipeline
 * so that this handler can intercept HTTP requests after {@link HttpMessageDecoder}
 * converts {@link ByteBuf}s into HTTP requests.
 */
public abstract class HttpContentDecoder extends MessageToMessageDecoder<Object, Object> {

    private EmbeddedByteChannel decoder;

    /**
     * Creates a new instance.
     */
    protected HttpContentDecoder() {
        super(HttpObject.class);
    }

    @Override
    public Object decode(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (msg instanceof HttpResponse && ((HttpResponse) msg).getStatus().getCode() == 100) {
            // 100-continue response must be passed through.
            return msg;
        }
        if (msg instanceof HttpMessage) {
            HttpMessage m = (HttpMessage) msg;

            cleanup();

            // Determine the content encoding.
            String contentEncoding = m.getHeader(HttpHeaders.Names.CONTENT_ENCODING);
            if (contentEncoding != null) {
                contentEncoding = contentEncoding.trim();
            } else {
                contentEncoding = HttpHeaders.Values.IDENTITY;
            }

            boolean hasContent =
                    m.getTransferEncoding().isMultiple() || m.getContent().readable();
            if (hasContent && (decoder = newContentDecoder(contentEncoding)) != null) {
                if (m.getTransferEncoding().isMultiple()) {
                    // Forward the decoded content as soon as it is produced rather than
                    // accumulating the whole (possibly huge) decoded output of a chunk.
                    addForwarder(decoder, new ChunkForwarder(ctx, decoder));
                }

                // Decode the content and remove or replace the existing headers
                // so that the message looks like a decoded message.
                m.setHeader(
                        HttpHeaders.Names.CONTENT_ENCODING,
                        getTargetContentEncoding(contentEncoding));

                if (m.getTransferEncoding().isSingle()) {
                    ByteBuf content = m.getContent();
                    // Decode the content
                    ByteBuf newContent = Unpooled.buffer();
                    decode(content, newContent);
                    finishDecode(newContent);

                    // Replace the content.
                    m.setContent(newContent);
                    if (m.containsHeader(HttpHeaders.Names.CONTENT_LENGTH)) {
                        m.setHeader(
                                HttpHeaders.Names.CONTENT_LENGTH,
                                Integer.toString(newContent.readableBytes()));
                    }
                }
            }
        } else if (msg instanceof HttpChunk) {
            HttpChunk c = (HttpChunk) msg;
            ByteBuf content = c.getContent();

            // Decode the chunk if necessary.
            if (decoder != null) {
                if (!c.isLast()) {
                    ByteBuf newContent = Unpooled.buffer();
                    decode(content, newContent);
                    if (newContent.readable()) {
                        c.setContent(newContent);
                    } else {
                        return null;
                    }
                } else {
                    ByteBuf lastProduct = Unpooled.buffer();
                    finishDecode(lastProduct);

                    // Generate an additional chunk if the decoder produced
                    // the last product on closure,
                    if (lastProduct.readable()) {
                        return new Object[] { new DefaultHttpChunk(lastProduct), c };
                    }
                }
            }
        }

        // Because HttpMessage and HttpChunk is a mutable object, we can simply forward it.
        return msg;
    }

    /**
     * Returns a new {@link DecoderEmbedder} that decodes the HTTP message
     * content encoded in the specified <tt>contentEncoding</tt>.
     *
     * @param contentEncoding the value of the {@code "Content-Encoding"} header
     * @return a new {@link DecoderEmbedder} if the specified encoding is supported.
     *         {@code null} otherwise (alternatively, you can throw an exception
     *         to block unknown encoding).
     */
    protected abstract EmbeddedByteChannel newContentDecoder(String contentEncoding) throws Exception;

    /**
     * Returns the expected content encoding of the decoded content.
     * This method returns {@code "identity"} by default, which is the case for
     * most decoders.
     *
     * @param contentEncoding the value of the {@code "Content-Encoding"} header
     * @return the expected content encoding of the new content
     */
    protected String getTargetContentEncoding(String contentEncoding) throws Exception {
        return HttpHeaders.Values.IDENTITY;
    }

    @Override
    public void afterRemove(ChannelHandlerContext ctx) throws Exception {
        cleanup();
        super.afterRemove(ctx);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        cleanup();
        super.channelInactive(ctx);
    }

    private void cleanup() {
        EmbeddedByteChannel decoder = this.decoder;
        if (decoder != null) {
            // Clean-up the previous decoder if not cleaned up correctly.
            // Reset the field first so that nothing produced on closure is forwarded.
            this.decoder = null;
            if (decoder.finish()) {
                fetchDecoderOutput(decoder, Unpooled.buffer());
            }
        }
    }

    private void decode(ByteBuf in, ByteBuf out) {
        // Keep a local reference as the decoder might be cleaned up while
        // the decoded content is forwarded.
        EmbeddedByteChannel decoder = this.decoder;
        decoder.writeInbound(in);
        fetchDecoderOutput(decoder, out);
    }

    private void finishDecode(ByteBuf out) {
        EmbeddedByteChannel decoder = this.decoder;
        if (decoder.finish()) {
            fetchDecoderOutput(decoder, out);
        }
        this.decoder = null;
    }

    private static void fetchDecoderOutput(EmbeddedByteChannel decoder, ByteBuf out) {
        for (;;) {
            ByteBuf buf = (ByteBuf) decoder.readInbound();
            if (buf == null) {
                break;
            }
            out.writeBytes(buf);
        }
    }

    private static void addForwarder(EmbeddedByteChannel decoder, ChunkForwarder forwarder) {
        // The last two handlers of an embedded channel are the ones which collect its inbound
        // messages and bytes, so place the forwarder right in front of them.
        List<String> names = decoder.pipeline().names();
        decoder.pipeline().addBefore(names.get(names.size() - 2), "forwarder", forwarder);
    }

    /**
     * Forwards the content decoded by the content decoder as {@link HttpChunk}s as soon as it
     * is produced, so that the decoded content of a chunk is never accumulated as a whole.
     */
    private final class ChunkForwarder extends ChannelInboundByteHandlerAdapter {

        private final ChannelHandlerContext ctx;
        private final EmbeddedByteChannel channel;

        ChunkForwarder(ChannelHandlerContext ctx, EmbeddedByteChannel channel) {
            this.ctx = ctx;
            this.channel = channel;
        }

        @Override
        public void inboundBufferUpdated(ChannelHandlerContext embedderCtx, ByteBuf in) throws Exception {
            if (!in.readable()) {
                return;
            }
            if (decoder != channel) {
                // The content decoder has been cleaned up already; discard what is left.
                in.skipBytes(in.readableBytes());
                return;
            }
            ByteBuf content = in.readBytes(in.readableBytes());
            if (ChannelHandlerUtil.unfoldAndAdd(ctx, new DefaultHttpChunk(content), true)) {
                ctx.fireInboundBufferUpdated();
            }
        }
    }
}
