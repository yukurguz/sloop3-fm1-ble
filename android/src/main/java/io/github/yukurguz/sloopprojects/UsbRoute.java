// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** Recording policy and PCM pump, exercised on the host without Android. */
final class UsbRoute {
    static final String PRODUCT = "FM-1 SLOOP 3";
    static final String DISCONNECTED = "USB-вход FM-1 отключён или изменился. Запись остановлена.";
    static final String BAD_FORMAT = "FM-1 требует стереовход PCM16 с частотой 44,1 или 48 кГц.";

    private UsbRoute() {}

    // hal/fm1/usb.c — the updater and unrelated pid.codes boards share this VID/PID.
    static boolean isFm1(int vid, int pid, String product, boolean midiIn, boolean midiOut, boolean audioIn) {
        return vid == 0x1209 && pid == 1 && PRODUCT.equals(product) && midiIn && midiOut && audioIn;
    }

    static boolean isAudioIn(int iface, int alt, int address, int type, int packetBytes, int interval) {
        return iface == 2 && alt == 1 && address == 0x84 && type == 1 && packetBytes == 49 * 4 && interval == 1;
    }

    static void checkRoute(int expected, int observed, boolean usbInput, boolean running) throws IOException {
        if (!running || !usbInput || expected != observed) throw new IOException(DISCONNECTED);
    }

    static void checkFormat(int rate, int channels, boolean pcm16) throws IOException {
        if ((rate != 44100 && rate != 48000) || channels != 2 || !pcm16) throw new IOException(BAD_FORMAT);
    }

    static boolean supports(int[] rates, int requested) {
        // Android uses an empty list for arbitrary rates.
        if (rates.length == 0) return true;
        for (int rate : rates) if (rate == requested) return true;
        return false;
    }

    interface Input extends AutoCloseable {
        int deviceRate(); // 0 if Android does not expose the device format
        String details();
        void verify() throws IOException;
        int read(short[] data) throws IOException;
        @Override void close();
    }

    interface Factory {
        // null means unsupported format, never a route/permission failure
        Input open(int rate) throws IOException;
    }

    static void run(Factory source, CaptureSource.Sink sink, BooleanSupplier stopped) {
        String error = "";
        try {
            if (!stopped.getAsBoolean()) capture(source, sink, stopped);
        } catch (IOException | RuntimeException e) {
            error = e.getMessage();
            if (error == null || error.isEmpty()) error = "Ошибка записи с USB-входа FM-1.";
        } finally {
            sink.ended(error);
        }
    }

    private static void capture(Factory source, CaptureSource.Sink sink, BooleanSupplier stopped)
            throws IOException {
        for (int rate : new int[]{44100, 48000}) {
            if (stopped.getAsBoolean()) return;
            try (Input in = source.open(rate)) {
                if (in == null || stopped.getAsBoolean()) continue;
                in.verify();
                // If Android chose a 48 kHz input for a 44.1 kHz client, ask for a
                // matching stream before creating any file or delivering samples.
                if (rate == 44100 && in.deviceRate() == 48000) continue;
                sink.format(rate, 2, in.details());
                pump(in, sink, stopped);
                return;
            }
        }
        if (!stopped.getAsBoolean()) throw new IOException(BAD_FORMAT);
    }

    private static void pump(Input in, CaptureSource.Sink sink, BooleanSupplier stopped) throws IOException {
        short[] data = new short[4096];
        long lastData = System.nanoTime();
        while (!stopped.getAsBoolean()) {
            in.verify();
            int count = in.read(data);
            // Android may route a live AudioRecord to the internal mic on unplug.
            // Never give the sink the buffer that straddled a route change.
            in.verify();
            if (stopped.getAsBoolean()) break;
            if (count < 0 || count > data.length || (count & 1) != 0)
                throw new IOException("Ошибка чтения USB-аудио FM-1 (" + count + ").");
            if (count != 0) {
                sink.pcm(data, 0, count);
                lastData = System.nanoTime();
            } else if (System.nanoTime() - lastData > 1_500_000_000L) {
                throw new IOException("Нет потока USB-аудио от FM-1.");
            }
            if (count < data.length && !stopped.getAsBoolean()) {
                try {
                    Thread.sleep(12);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Запись USB прервана.", e);
                }
            }
        }
    }
}
