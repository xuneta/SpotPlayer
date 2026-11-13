package com.arman.spotplayer;

import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Mid/side (karaoke-style) gains applied inside ExoPlayer's audio chain.
 *
 * Splits each stereo pair into mid = (L+R)/2 (center: vocals, kick, bass,
 * snare) and side = (L-R)/2 (stereo: guitars, synths, hats, reverb), scales
 * each, then recombines. Turning mid down quiets the vocals — but the kick
 * and bass go with them, because they live in the center too. This is NOT
 * true stem separation; it is the light DSP trick, same slot as
 * BalanceProcessor (see Player.makePlayer).
 *
 * Anything that isn't stereo 16-bit int or 32-bit float PCM passes through
 * untouched, so playback can never break because of this processor.
 */
public final class MidSideProcessor extends BaseAudioProcessor {

    private volatile float gainMid = 1f;
    private volatile float gainSide = 1f;
    private int encoding = C.ENCODING_INVALID;
    private int channelCount = 2;

    /** Live-updateable gains; both default to 1 (no change). Range 0..1. */
    public void setGains(float mid, float side) {
        gainMid = mid;
        gainSide = side;
    }

    @Override
    protected AudioProcessor.AudioFormat onConfigure(
            AudioProcessor.AudioFormat inputAudioFormat)
            throws AudioProcessor.UnhandledAudioFormatException {
        encoding = inputAudioFormat.encoding;
        channelCount = inputAudioFormat.channelCount;
        // Accept everything we can scale; anything else is passed through
        // by queueInput instead of throwing here (never break playback).
        return inputAudioFormat;
    }

    @Override
    public void queueInput(ByteBuffer input) {
        int remaining = input.remaining();
        if (remaining == 0) return;
        float gm = gainMid;
        float gs = gainSide;
        boolean scalable = channelCount == 2
                && (encoding == C.ENCODING_PCM_16BIT
                || encoding == C.ENCODING_PCM_FLOAT)
                && !(gm == 1f && gs == 1f);
        ByteBuffer out = replaceOutputBuffer(remaining);
        if (!scalable) {
            out.put(input);
            out.flip();
            return;
        }
        ByteBuffer in = input.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        out.order(ByteOrder.LITTLE_ENDIAN);
        if (encoding == C.ENCODING_PCM_16BIT) {
            int n = remaining / 2; // sample pairs = n / 2
            for (int i = 0; i + 1 < n; i += 2) {
                int l = in.getShort();
                int r = in.getShort();
                int mid = (l + r) / 2;
                int side = (l - r) / 2;
                int ol = clamp16((int) (mid * gm + side * gs));
                int orr = clamp16((int) (mid * gm - side * gs));
                out.putShort((short) ol);
                out.putShort((short) orr);
            }
            while (in.hasRemaining()) out.put(in.get());
        } else { // ENCODING_PCM_FLOAT
            int n = remaining / 4;
            for (int i = 0; i + 1 < n; i += 2) {
                float l = in.getFloat();
                float r = in.getFloat();
                float mid = (l + r) * 0.5f;
                float side = (l - r) * 0.5f;
                out.putFloat(mid * gm + side * gs);
                out.putFloat(mid * gm - side * gs);
            }
            while (in.hasRemaining()) out.put(in.get());
        }
        // The duplicate was consumed, not the pipeline buffer: mark the
        // original input consumed exactly as the old code did (it read from
        // input directly), so ExoPlayer's chain does not re-feed it.
        input.position(input.limit());
        out.flip();
    }

    private static int clamp16(int v) {
        if (v > 32767) return 32767;
        if (v < -32768) return -32768;
        return v;
    }
}
