package com.mentalfrostbyte.jello.notebot.transcribe;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.BitstreamException;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.DecoderException;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

/** Decodes an MP3 held in memory to what {@link SongTranscriber} listens to: mono at its sample rate. */
public final class Mp3Samples {

    /** More than any song, and a bound on the memory one takes. */
    private static final int MAX_SECONDS = 12 * 60;
    private static final int MAX_BAD_FRAMES = 32;

    private Mp3Samples() {
    }

    public static float[] decode(final byte[] mp3) throws IOException {
        Bitstream stream = new Bitstream(new ByteArrayInputStream(mp3));
        Decoder decoder = new Decoder();
        Resampler out = new Resampler();
        int badFrames = 0;
        try {
            while (out.size < MAX_SECONDS * SongTranscriber.SAMPLE_RATE) {
                Header header = stream.readFrame();
                if (header == null) {
                    break;
                }
                try {
                    SampleBuffer frame = (SampleBuffer) decoder.decodeFrame(header, stream);
                    short[] pcm = frame.getBuffer();
                    int channels = Math.max(1, decoder.getOutputChannels());
                    double ratio = (double) decoder.getOutputFrequency() / SongTranscriber.SAMPLE_RATE;
                    for (int i = 0; i + channels <= frame.getBufferLength(); i += channels) {
                        float sum = 0.0F;
                        for (int c = 0; c < channels; c++) {
                            sum += pcm[i + c];
                        }
                        out.feed(sum / channels / 32768.0F, ratio);
                    }
                    badFrames = 0;
                } catch (final DecoderException | ArrayIndexOutOfBoundsException broken) {
                    if (++badFrames > MAX_BAD_FRAMES) {
                        throw new IOException("The audio cannot be decoded", broken);
                    }
                }
                stream.closeFrame();
            }
        } catch (final BitstreamException broken) {
            if (out.size == 0) {
                throw new IOException("This is not MP3 audio", broken);
            }
            // A cut-off tail loses only itself.
        } finally {
            try {
                stream.close();
            } catch (final BitstreamException ignored) {
                // Closing.
            }
        }
        if (out.size == 0) {
            throw new IOException("This is not MP3 audio");
        }
        return Arrays.copyOf(out.samples, out.size);
    }

    /** Averages the input over each output sample's span. */
    private static final class Resampler {
        private float[] samples = new float[SongTranscriber.SAMPLE_RATE * 60];
        private int size;
        private double pending;
        private double sum;
        private int count;

        private void feed(final float sample, final double ratio) {
            this.sum += sample;
            this.count++;
            this.pending += 1.0;
            while (this.pending >= ratio) {
                this.pending -= ratio;
                if (this.size == this.samples.length) {
                    this.samples = Arrays.copyOf(this.samples, this.samples.length * 2);
                }
                this.samples[this.size++] = this.count == 0 ? sample : (float) (this.sum / this.count);
                this.sum = 0.0;
                this.count = 0;
            }
        }
    }
}
