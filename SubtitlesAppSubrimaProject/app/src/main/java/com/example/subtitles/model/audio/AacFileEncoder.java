package com.example.subtitles.model.audio;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Turns 16-bit mono PCM into AAC-LC at 32 kbit/s in an MPEG-4 file (about 14 MB an hour).
 * Not thread-safe; the caller serialises all calls.
 */
public final class AacFileEncoder implements SessionAudio.Encoder {

    private static final int BIT_RATE = 32_000;
    private static final int MAX_INPUT_SIZE = 16_384;
    /** While recording: never hold up the microphone thread for long. */
    private static final long INPUT_WAIT_US = 10_000;
    private static final long CLOSE_WAIT_US = 10_000;
    private static final long CLOSE_LIMIT_NS = 2_000_000_000L;

    private final File file;
    private final int sampleRate;
    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

    private long samplesWritten;
    private int track = -1;
    private boolean isMuxerStarted;
    private boolean isClosed;

    public AacFileEncoder(File file, int sampleRate) throws IOException {
        this.file = file;
        this.sampleRate = sampleRate;
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE);
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (IOException | RuntimeException e) {
            codec.release();
            throw e instanceof IOException ? (IOException) e : new IOException("cannot start the encoder", e);
        }
    }

    @Override
    public void write(short[] pcm, int length) throws IOException {
        if (isClosed) throw new IOException("already closed");
        try {
            int offset = 0;
            while (offset < length) {
                int index = codec.dequeueInputBuffer(INPUT_WAIT_US);
                if (index < 0) {
                    drain(0);
                    continue;
                }
                ByteBuffer in = codec.getInputBuffer(index);
                if (in == null) throw new IOException("no input buffer");
                in.clear();
                in.order(ByteOrder.LITTLE_ENDIAN);
                int count = Math.min(length - offset, in.remaining() / 2);
                for (int i = 0; i < count; i++) in.putShort(pcm[offset + i]);
                codec.queueInputBuffer(index, 0, count * 2, timeUs(), 0);
                samplesWritten += count;
                offset += count;
                drain(0);
            }
        } catch (IllegalStateException e) {
            throw new IOException("encoder failed", e);
        }
    }

    @Override
    public void close() throws IOException {
        if (isClosed) return;
        isClosed = true;
        IOException problem = null;
        try {
            long limit = System.nanoTime() + CLOSE_LIMIT_NS;
            boolean isEndQueued = false;
            boolean isEnd = false;
            while (!isEnd && System.nanoTime() < limit) {
                if (!isEndQueued) {
                    int index = codec.dequeueInputBuffer(CLOSE_WAIT_US);
                    if (index >= 0) {
                        codec.queueInputBuffer(index, 0, 0, timeUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        isEndQueued = true;
                    }
                }
                isEnd = drain(CLOSE_WAIT_US);
            }
            if (!isEnd) problem = new IOException("the encoder did not finish in time");
        } catch (IllegalStateException e) {
            problem = new IOException("encoder failed while finishing", e);
        } finally {
            try {
                codec.stop();
            } catch (IllegalStateException ignored) {
                // released below either way
            }
            codec.release();
            if (isMuxerStarted) {
                try {
                    muxer.stop();
                } catch (IllegalStateException e) {
                    if (problem == null) problem = new IOException("cannot finish the file", e);
                }
            }
            muxer.release();
        }
        if (problem == null && !isMuxerStarted) problem = new IOException("no audio");
        if (problem != null) {
            if (file.exists() && !file.delete()) file.deleteOnExit();
            throw problem;
        }
    }

    /** Moves finished audio into the file; true once the end of the stream came out. */
    private boolean drain(long waitUs) throws IOException {
        while (true) {
            int index = codec.dequeueOutputBuffer(info, waitUs);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (isMuxerStarted) throw new IOException("format changed twice");
                track = muxer.addTrack(codec.getOutputFormat());
                muxer.start();
                isMuxerStarted = true;
                continue;
            }
            if (index < 0) return false;
            ByteBuffer out = codec.getOutputBuffer(index);
            boolean isConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            if (out != null && !isConfig && isMuxerStarted && info.size > 0) {
                muxer.writeSampleData(track, out, info);
            }
            codec.releaseOutputBuffer(index, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
        }
    }

    private long timeUs() {
        return samplesWritten * 1_000_000L / sampleRate;
    }
}
