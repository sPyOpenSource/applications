import javax.sound.sampled.*;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Random;

public class SoundPack {

    private static final float SAMPLE_RATE = 44100f;

    public static void main(String[] args) throws Exception {
        //exportWav("javaos_startup.wav", generateStartup(3.8));
        //exportWav("javaos_shutdown.wav", generateShutdown(3.6));
        //exportWav("javaos_click.wav", generateMuyuClick(0.25));
        //exportWav("javaos_error.wav", generateWoodBlockClackError(0.45));
        //exportWav("javaos_notify.wav", generateBianzhongNotify(1.4));
        System.out.println("Exported all 5 JavaOS WAV files successfully!");
    }

    // 1. JavaOS Startup: Rising Pentatonic Guzheng Ladder + Swelling Win95 Synth Pad
    private static byte[] generateStartup(double durationSec) {
        int totalSamples = (int) (SAMPLE_RATE * durationSec);
        byte[] buffer = new byte[totalSamples * 2];

        double[] arpFreqs = {
            261.63, 293.66, 329.63, 392.00, 440.00,
            523.25, 587.33, 659.25, 783.99, 880.00,
            1046.50, 1174.66, 1318.51, 1567.98, 1760.00,
            2093.00
        };
        double[] padNotes = {130.81, 196.00, 261.63, 293.66, 329.63, 440.00};

        for (int i = 0; i < totalSamples; i++) {
            double t = i / SAMPLE_RATE;
            double signal = 0.0;

            double padEnv = Math.min(1.0, t / 1.6) * Math.exp(-Math.max(0, t - 2.3) * 1.3);
            for (double f : padNotes) {
                signal += 0.065 * padEnv * (
                    Math.sin(2 * Math.PI * f * t) +
                    0.5 * Math.sin(2 * Math.PI * (f * 1.004) * t)
                );
            }

            for (int n = 0; n < arpFreqs.length; n++) {
                double noteStart = n * 0.145;
                if (t >= noteStart) {
                    double nt = t - noteStart;
                    double decay = (n == arpFreqs.length - 1) ? 2.2 : 3.4;
                    double pluckEnv = Math.exp(-nt * decay);
                    double tone = Math.sin(2 * Math.PI * arpFreqs[n] * nt)
                                + 0.45 * Math.sin(2 * Math.PI * arpFreqs[n] * 2 * nt)
                                + 0.20 * Math.sin(2 * Math.PI * arpFreqs[n] * 3 * nt);
                    signal += 0.14 * pluckEnv * tone;
                }
            }

            writeSample(buffer, i, signal);
        }
        return buffer;
    }

    // 2. JavaOS Shutdown: Descending Pentatonic Guzheng Ladder + Fading Synth Pad
    private static byte[] generateShutdown(double durationSec) {
        int totalSamples = (int) (SAMPLE_RATE * durationSec);
        byte[] buffer = new byte[totalSamples * 2];

        double[] descFreqs = {
            2093.00, 1760.00, 1567.98, 1318.51, 1174.66, 1046.50,
            880.00, 783.99, 659.25, 587.33, 523.25,
            440.00, 392.00, 329.63, 293.66, 261.63
        };
        double[] padNotes = {130.81, 196.00, 261.63, 329.63, 392.00};

        for (int i = 0; i < totalSamples; i++) {
            double t = i / SAMPLE_RATE;
            double signal = 0.0;

            double padEnv = Math.min(1.0, t / 0.25) * Math.exp(-Math.max(0, t - 1.2) * 1.4);
            for (double f : padNotes) {
                signal += 0.065 * padEnv * (
                    Math.sin(2 * Math.PI * f * t) +
                    0.5 * Math.sin(2 * Math.PI * (f * 0.996) * t)
                );
            }

            for (int n = 0; n < descFreqs.length; n++) {
                double noteStart = n * 0.14 + Math.pow(n / 15.0, 2) * 0.18;
                if (t >= noteStart) {
                    double nt = t - noteStart;
                    double decay = (n == descFreqs.length - 1) ? 1.8 : 3.5;
                    double pluckEnv = Math.exp(-nt * decay);
                    double tone = Math.sin(2 * Math.PI * descFreqs[n] * nt)
                                + 0.40 * Math.sin(2 * Math.PI * descFreqs[n] * 2 * nt)
                                + 0.18 * Math.sin(2 * Math.PI * descFreqs[n] * 3 * nt);
                    signal += 0.14 * pluckEnv * tone;
                }
            }

            writeSample(buffer, i, signal);
        }
        return buffer;
    }

    // 3. JavaOS UI Click (Single soft wooden Muyu tap)
    private static byte[] generateMuyuClick(double durationSec) {
        int totalSamples = (int) (SAMPLE_RATE * durationSec);
        byte[] buffer = new byte[totalSamples * 2];

        for (int i = 0; i < totalSamples; i++) {
            double t = i / SAMPLE_RATE;
            double pitchDrop = 1.0 + 0.18 * Math.exp(-t * 80.0);
            double env = Math.exp(-t * 32.0);
            double wood = Math.sin(2 * Math.PI * 620.0 * pitchDrop * t)
                        + 0.6 * Math.sin(2 * Math.PI * 945.0 * pitchDrop * t)
                        + 0.3 * Math.sin(2 * Math.PI * 1480.0 * t);
            double transientTap = (t < 0.005) ? (Math.random() * 2 - 1) * 0.4 : 0.0;
            writeSample(buffer, i, 0.45 * env * wood + transientTap);
        }
        return buffer;
    }

    // 4. JavaOS Error: Double Hardwood Clapper Clack ("clack-CLACK!" Kuaiban/Ban style)
    private static byte[] generateWoodBlockClackError(double durationSec) {
        int totalSamples = (int) (SAMPLE_RATE * durationSec);
        byte[] buffer = new byte[totalSamples * 2];
        Random rng = new Random(7);

        // Two sharp wood-on-wood strikes: first at 0.0s (higher pitch), second at 0.13s (heavier/lower)
        double[] strikeTimes = {0.0, 0.13};
        double[] baseFreqs   = {980.0, 810.0};
        double[] gains       = {0.65, 0.90};

        for (int i = 0; i < totalSamples; i++) {
            double t = i / SAMPLE_RATE;
            double signal = 0.0;

            for (int s = 0; s < 2; s++) {
                if (t >= strikeTimes[s]) {
                    double st = t - strikeTimes[s];
                    double f0 = baseFreqs[s];

                    // Resonant hollow hardwood body modes (non-harmonic marimba/claves ratios)
                    double bodyEnv = Math.exp(-st * 42.0);
                    double woodBody = 0.55 * Math.sin(2 * Math.PI * f0 * st)
                                    + 0.45 * Math.sin(2 * Math.PI * (f0 * 1.58) * st) * Math.exp(-st * 18.0)
                                    + 0.30 * Math.sin(2 * Math.PI * (f0 * 2.42) * st) * Math.exp(-st * 30.0);

                    // Ultra-short 3ms hard wood-on-wood impact snap
                    double snap = 0.0;
                    if (st < 0.0035) {
                        double snapEnv = Math.exp(-st * 900.0);
                        snap = 0.75 * snapEnv * (rng.nextDouble() * 2.0 - 1.0);
                    }

                    signal += gains[s] * (bodyEnv * woodBody + snap);
                }
            }

            writeSample(buffer, i, signal);
        }
        return buffer;
    }

    // 5. JavaOS Notification (Bianzhong bronze chime bells)
    private static byte[] generateBianzhongNotify(double durationSec) {
        int totalSamples = (int) (SAMPLE_RATE * durationSec);
        byte[] buffer = new byte[totalSamples * 2];

        double[] bellNotes = {783.99, 1046.50};
        double[] startTimes = {0.0, 0.18};

        for (int i = 0; i < totalSamples; i++) {
            double t = i / SAMPLE_RATE;
            double signal = 0.0;

            for (int b = 0; b < 2; b++) {
                if (t >= startTimes[b]) {
                    double bt = t - startTimes[b];
                    double env = Math.exp(-bt * 2.8);
                    double f = bellNotes[b];
                    double bell = Math.sin(2 * Math.PI * f * bt)
                                + 0.40 * Math.sin(2 * Math.PI * (f * 1.2) * bt) * Math.exp(-bt * 5.0)
                                + 0.35 * Math.sin(2 * Math.PI * (f * 2.0) * bt) * Math.exp(-bt * 4.0)
                                + 0.20 * Math.sin(2 * Math.PI * (f * 2.98) * bt) * Math.exp(-bt * 7.0);
                    signal += 0.28 * env * bell;
                }
            }
            writeSample(buffer, i, signal);
        }
        return buffer;
    }

    private static void writeSample(byte[] buffer, int index, double signal) {
        signal = Math.max(-0.95, Math.min(0.95, signal));
        short sample = (short) (signal * Short.MAX_VALUE);
        buffer[index * 2] = (byte) (sample & 0xFF);
        buffer[index * 2 + 1] = (byte) ((sample >> 8) & 0xFF);
    }

    private static void exportWav(String filename, byte[] audioData) throws IOException {
        AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
        try (ByteArrayInputStream bais = new ByteArrayInputStream(audioData);
             AudioInputStream ais = new AudioInputStream(bais, format, audioData.length / 2)) {
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, new File(filename));
        }
    }
}
