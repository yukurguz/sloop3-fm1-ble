// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;
import java.util.Arrays;

/** Host test for the exact rate negotiation, error handling and read loop used by UsbRecorder. */
public final class UsbRouteTest {
    private static int checks;
    private static final short[] LR = {Short.MIN_VALUE, 32767, 1, -2, 3000, -4000, 0, 23};

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        checks++;
    }

    private static final class Case implements UsbRoute.Factory, UsbRoute.Input, CaptureSource.Sink {
        int id = 91, channels = 2, deviceRate, rate, unsupported, length = LR.length, targetBlocks = 1;
        int attempts, opened, closed, reads, formats, fileRate, blocks, ends;
        boolean usb = true, running = true, pcm16 = true, stopped, noPermission;
        String failure = "", error;
        Runnable duringRead = () -> {};

        @Override public UsbRoute.Input open(int requested) throws IOException {
            check(opened == closed, "previous port closed before reopening");
            check(requested == (attempts++ == 0 ? 44100 : 48000), "44.1 first then 48");
            if (noPermission) throw new IOException("permission");
            if (unsupported == -1 || requested == unsupported) return null;
            opened++;
            rate = requested;
            return this;
        }
        @Override public int deviceRate() { return deviceRate; }
        @Override public String details() { return "USB #" + id; }
        @Override public void verify() throws IOException {
            UsbRoute.checkRoute(91, id, usb, running);
            UsbRoute.checkFormat(rate, channels, pcm16);
        }
        @Override public int read(short[] dst) {
            reads++;
            System.arraycopy(LR, 0, dst, 0, LR.length);
            duringRead.run();
            return length;
        }
        @Override public void close() { closed++; }
        @Override public void format(int hz, int ch, String details) throws IOException {
            check(++formats == 1 && hz == rate && ch == 2 && details.equals("USB #91"), "header");
            if ("header".equals(failure)) throw new IOException(failure);
            fileRate = hz;
        }
        @Override public void pcm(short[] data, int offset, int count) throws IOException {
            check(formats == 1 && fileRate == rate && count == LR.length &&
                    Arrays.equals(Arrays.copyOfRange(data, offset, offset + count), LR), "bit-exact LR");
            if ("disk full".equals(failure)) throw new IOException(failure);
            if (++blocks == targetBlocks) stopped = true;
        }
        @Override public void gap(long frames) { throw new AssertionError("no synthetic samples"); }
        @Override public void ended(String message) {
            check(++ends == 1 && opened == closed, "release precedes a single end");
            error = message;
        }
        void run(boolean success, int expectedBlocks) {
            UsbRoute.run(this, this, () -> stopped);
            check(ends == 1 && success == error.isEmpty() && blocks == expectedBlocks, "result: " + error);
        }
    }

    private static void descriptors() {
        check(UsbRoute.supports(new int[0], 44100), "unrestricted input");
        check(UsbRoute.supports(new int[]{48000, 44100}, 44100), "both rates");
        check(!UsbRoute.supports(new int[]{48000}, 44100), "48-only input");
        String name = "FM-1 SLOOP 3";
        check(UsbRoute.isFm1(0x1209, 1, name, true, true, true), "music firmware");
        check(!UsbRoute.isFm1(0x1209, 1, "SLOOP 3 Update", true, true, false), "updater");
        check(!UsbRoute.isFm1(0x1209, 1, "other", true, true, true), "shared PID");
        check(!UsbRoute.isFm1(0x1209, 2, name, true, true, true), "different PID");
        check(!UsbRoute.isFm1(0x1209, 1, name, true, true, false), "MIDI only");
        check(!UsbRoute.isFm1(0x1209, 1, name, true, false, true), "missing MIDI OUT");
        check(UsbRoute.isAudioIn(2, 1, 0x84, 1, 196, 1), "isochronous IN");
        check(!UsbRoute.isAudioIn(2, 1, 0x04, 1, 196, 1), "wrong direction");
        check(!UsbRoute.isAudioIn(2, 1, 0x84, 2, 196, 1), "bulk");
        check(!UsbRoute.isAudioIn(2, 0, 0x84, 1, 196, 1), "wrong alt");
        check(!UsbRoute.isAudioIn(2, 1, 0x84, 1, 192, 1), "wrong packet size");
    }

    public static void main(String[] args) {
        descriptors();
        Case c = new Case();
        c.deviceRate = 44100;
        c.targetBlocks = 4;
        c.run(true, 4);
        check(c.attempts == 1 && c.fileRate == 44100, "native rate");
        c = new Case();
        c.deviceRate = 48000;
        c.run(true, 1);
        check(c.opened == 2 && c.reads == 1 && c.fileRate == 48000, "avoid client resampling");
        c = new Case();
        c.unsupported = 44100;
        c.run(true, 1);
        check(c.attempts == 2 && c.opened == 1 && c.fileRate == 48000, "48-only client");
        c = new Case();
        c.unsupported = -1;
        c.run(false, 0);
        check(c.formats == 0, "no blank WAV on failure");
        c = new Case();
        c.noPermission = true;
        c.run(false, 0);
        check(c.attempts == 1 && c.opened == 0 && c.error.equals("permission"), "no permission");
        c = new Case();
        c.id = 43;
        c.run(false, 0);
        check(c.attempts == 1 && c.reads == 0 && c.formats == 0, "no other USB device");
        c = new Case();
        c.usb = false;
        c.run(false, 0);
        check(c.reads == 0 && c.formats == 0, "no built-in mic");
        c = new Case();
        c.channels = 1;
        c.run(false, 0);
        c = new Case();
        c.pcm16 = false;
        c.run(false, 0);
        Case unplug = new Case();
        unplug.targetBlocks = 2;
        unplug.duringRead = () -> { if (unplug.reads == 2) unplug.usb = false; };
        unplug.run(false, 1);
        check(unplug.error.equals(UsbRoute.DISCONNECTED), "throw out block during mic fallback");
        Case otherUsb = new Case();
        otherUsb.duringRead = () -> otherUsb.id++;
        otherUsb.run(false, 0);
        Case halted = new Case();
        halted.duringRead = () -> halted.running = false;
        halted.run(false, 0);
        Case mono = new Case();
        mono.duringRead = () -> mono.channels = 1;
        mono.run(false, 0);
        for (int bad : new int[]{-6, -1, 3, 4098}) {
            c = new Case();
            c.length = bad;
            c.run(false, 0);
        }
        for (String message : new String[]{"header", "disk full"}) {
            c = new Case();
            c.failure = message;
            c.run(false, 0);
            check(c.error.equals(message), "sink error propagated");
        }
        c = new Case();
        c.stopped = true;
        c.run(true, 0);
        check(c.attempts == 0, "stop before start");
        Case stop = new Case();
        stop.duringRead = () -> stop.stopped = true;
        stop.run(true, 0);
        c = new Case();
        c.length = 0;
        c.run(false, 0);
        check(c.reads > 1 && c.error.contains("USB"), "empty input timeout");
        new Case().run(true, 1);
        System.out.println("PASS UsbRouteTest: " + checks + " assertions, 23 capture scenarios + USB descriptors");
    }
}
