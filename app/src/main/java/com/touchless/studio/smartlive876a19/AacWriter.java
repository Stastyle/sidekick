package com.touchless.studio.smartlive876a19;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Writes 16 kHz mono PCM into an m4a file (AAC, about 14 MB an hour). One thread only. */
final class AacWriter {
    private static final int SAMPLE_RATE = 16000;

    private final MediaCodec codec;
    private final MediaMuxer muxer;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private int track = -1;
    private boolean started, failed;
    private long samples;

    AacWriter(File out) throws IOException {
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        MediaCodec c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaMuxer m;
        try {
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            c.start();
            m = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        } catch (Exception e) {
            c.release();
            throw new IOException(e);
        }
        codec = c;
        muxer = m;
    }

    /** 16-bit mono PCM. A failure turns the writer off; the recording goes on without the audio file. */
    void write(byte[] pcm, int length) {
        if (failed) return;
        try {
            int offset = 0;
            int waits = 0;
            while (offset < length) {
                int index = codec.dequeueInputBuffer(10000);
                if (index >= 0) {
                    ByteBuffer in = codec.getInputBuffer(index);
                    if (in == null) throw new IllegalStateException("no input buffer");
                    in.clear();
                    int n = Math.min(in.remaining(), length - offset) & ~1;
                    if (n <= 0) throw new IllegalStateException("input buffer too small");
                    in.put(pcm, offset, n);
                    codec.queueInputBuffer(index, 0, n, samples * 1000000L / SAMPLE_RATE, 0);
                    samples += n / 2;
                    offset += n;
                    waits = 0;
                } else if (++waits > 300) {
                    throw new IllegalStateException("encoder stuck");
                }
                drain(false);
            }
        } catch (Exception e) {
            failed = true;
        }
    }

    private void drain(boolean end) {
        int idle = 0;
        while (true) {
            int index = codec.dequeueOutputBuffer(info, end ? 10000 : 0);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end || ++idle > 200) return;
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!started) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    started = true;
                }
            } else if (index >= 0) {
                ByteBuffer out = codec.getOutputBuffer(index);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                if (info.size > 0 && started && out != null) {
                    out.position(info.offset);
                    out.limit(info.offset + info.size);
                    muxer.writeSampleData(track, out, info);
                }
                codec.releaseOutputBuffer(index, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }

    /** Finishes the file. True when a playable file was written. */
    boolean close() {
        boolean ok = false;
        try {
            if (!failed) {
                int index = -1;
                for (int i = 0; i < 100 && index < 0; i++) index = codec.dequeueInputBuffer(10000);
                if (index >= 0) {
                    codec.queueInputBuffer(index, 0, 0, samples * 1000000L / SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    drain(true);
                }
                ok = started && samples > 0;
            }
        } catch (Exception e) {
            ok = false;
        }
        try {
            codec.stop();
        } catch (Exception ignored) {
        }
        codec.release();
        try {
            if (started) muxer.stop();
        } catch (Exception e) {
            ok = false;
        }
        try {
            muxer.release();
        } catch (Exception ignored) {
        }
        return ok;
    }
}
