// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/** A full second of distinguishable left and right PCM through the real capture pump and WAV writer. */
public final class UsbRouteWavTest implements UsbRoute.Input, CaptureSource.Sink {
    private final int hz;
    private final boolean unplug;
    private final File folder;
    private int produced, ends;
    private boolean usb = true, closed;
    private WavTake wav;
    private String error;

    private UsbRouteWavTest(File folder, int hz, boolean unplug) {
        this.folder = folder;
        this.hz = hz;
        this.unplug = unplug;
    }

    private static void require(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static short value(int sample) {
        return (short)(sample * 631 + (sample % 2 == 0 ? 0 : 257));
    }

    @Override public int deviceRate() { return hz; }
    @Override public String details() { return "USB"; }
    @Override public void verify() throws IOException { UsbRoute.checkRoute(7, 7, usb, true); }
    @Override public int read(short[] samples) {
        if (produced == 2 * hz) {
            usb = false;
            samples[0] = samples[1] = -1234;
            return 2;
        }
        int count = Math.min(samples.length, 2 * hz - produced);
        for (int i = 0; i < count; i++) samples[i] = value(produced++);
        return count;
    }
    @Override public void close() { closed = true; }
    @Override public void format(int rate, int channels, String details) throws IOException {
        require(wav == null && rate == hz && channels == 2 && details.equals("USB"));
        wav = new WavTake(folder, details, rate, channels);
    }
    @Override public void pcm(short[] data, int offset, int count) throws IOException {
        wav.write(data, offset, count);
    }
    @Override public void gap(long frames) { throw new AssertionError(); }
    @Override public void ended(String message) {
        require(++ends == 1 && closed && wav != null);
        error = message;
        try { wav.close(); }
        catch (IOException e) { throw new AssertionError(e); }
    }

    private void exercise() throws IOException {
        UsbRoute.run(request -> request == hz ? this : null, this,
                () -> !unplug && wav != null && wav.frames() == hz);
        require(ends == 1 && error.equals(unplug ? UsbRoute.DISCONNECTED : ""));
        require(wav.frames() == hz && wav.missing() == 0 && wav.clipped());
        byte[] data = Files.readAllBytes(wav.file().toPath());
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        require(data.length == 44 + hz * 4 && b.getInt(0) == 0x46464952 && b.getInt(4) == data.length - 8);
        require(b.getInt(8) == 0x45564157 && b.getShort(20) == 1 && b.getShort(22) == 2);
        require(b.getInt(24) == hz && b.getInt(28) == hz * 4 && b.getShort(32) == 4);
        require(b.getShort(34) == 16 && b.getInt(40) == hz * 4);
        for (int i = 0; i < hz * 2; i++) require(b.getShort(44 + i * 2) == value(i));
        System.out.println("PASS " + hz + " Hz, stereo, 1 s, " + (hz * 2)
                + " samples identical, clipped flag, " + (unplug ? "unplug" : "stop") + " -> " + wav.file());
    }

    public static void main(String[] args) throws IOException {
        File folder = args.length == 1 ? new File(args[0]) : Files.createTempDirectory("usb-wav-test").toFile();
        for (int rate : new int[]{44100, 48000})
            for (boolean disconnect : new boolean[]{false, true})
                new UsbRouteWavTest(folder, rate, disconnect).exercise();
    }
}
