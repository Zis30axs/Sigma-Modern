package com.mentalfrostbyte.jello.notebot.transcribe;

/** An in-place iterative radix-2 FFT; the arrays' length must be a power of two. */
final class Fft {

    private Fft() {
    }

    static void transform(final float[] re, final float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                float t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int length = 2; length <= n; length <<= 1) {
            double angle = -2.0 * Math.PI / length;
            double stepRe = Math.cos(angle);
            double stepIm = Math.sin(angle);
            for (int i = 0; i < n; i += length) {
                double turnRe = 1.0;
                double turnIm = 0.0;
                for (int k = 0; k < length / 2; k++) {
                    int a = i + k;
                    int b = a + length / 2;
                    float xr = (float) (re[b] * turnRe - im[b] * turnIm);
                    float xi = (float) (re[b] * turnIm + im[b] * turnRe);
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                    double next = turnRe * stepRe - turnIm * stepIm;
                    turnIm = turnRe * stepIm + turnIm * stepRe;
                    turnRe = next;
                }
            }
        }
    }
}
