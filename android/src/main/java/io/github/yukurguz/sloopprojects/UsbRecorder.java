// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.AudioRouting;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;

/** Android owns the USB interfaces. Only capture the FM-1's UAC input, leaving MIDI alone. */
final class UsbRecorder implements CaptureSource {
    private final Context context;
    private volatile boolean stopped;
    private boolean active;

    UsbRecorder(Context context) {
        this.context = context.getApplicationContext();
    }

    static String availability(Context context) {
        try {
            checkDevice(context);
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                selectPort(context.getSystemService(AudioManager.class));
            return "";
        } catch (IOException e) {
            return e.getMessage();
        } catch (RuntimeException e) {
            return "Android не разрешил проверить USB-вход.";
        }
    }

    private static void checkDevice(Context context) throws IOException {
        UsbManager usb = context.getSystemService(UsbManager.class);
        if (usb == null) throw new IOException("Для записи нужен USB Host (OTG).");
        int count = 0;
        for (UsbDevice device : usb.getDeviceList().values()) {
            boolean midiIn = false, midiOut = false, audio = false;
            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface iface = device.getInterface(i);
                if (iface.getInterfaceClass() != UsbConstants.USB_CLASS_AUDIO) continue;
                for (int j = 0; j < iface.getEndpointCount(); j++) {
                    UsbEndpoint ep = iface.getEndpoint(j);
                    if (iface.getInterfaceSubclass() == 3 && iface.getId() == 1
                            && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        midiIn |= ep.getAddress() == 0x81;
                        midiOut |= ep.getAddress() == 1;
                    }
                    if (iface.getInterfaceSubclass() == 2)
                        audio |= UsbRoute.isAudioIn(iface.getId(), iface.getAlternateSetting(),
                                ep.getAddress(), ep.getType(), ep.getMaxPacketSize(), ep.getInterval());
                }
            }
            if (UsbRoute.isFm1(device.getVendorId(), device.getProductId(), device.getProductName(),
                    midiIn, midiOut, audio)) count++;
        }
        if (count == 0) throw new IOException("Подключи FM-1 в музыкальном режиме SLOOP 3 по USB (OTG).");
        if (count != 1) throw new IOException("Оставь подключённым один FM-1.");
    }

    private static boolean usbInput(AudioDeviceInfo port) {
        return port != null && port.isSource() && (port.getType() == AudioDeviceInfo.TYPE_USB_DEVICE
                || port.getType() == AudioDeviceInfo.TYPE_USB_HEADSET);
    }

    private static AudioDeviceInfo selectPort(AudioManager audio) throws IOException {
        if (audio == null) throw new IOException("Аудиослужба Android недоступна.");
        AudioDeviceInfo selected = null;
        // Android uses distinct IDs for UsbDevice and audio ports. Never guess an
        // unnamed port just because there is only one USB input in AudioManager.
        for (AudioDeviceInfo port : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (!usbInput(port) || !String.valueOf(port.getProductName()).endsWith(UsbRoute.PRODUCT)) continue;
            if (selected != null) throw new IOException("Найдено несколько входов FM-1.");
            selected = port;
        }
        if (selected == null)
            throw new IOException("Android не показал вход FM-1 SLOOP 3. Проверь маршрутизацию USB-аудио.");
        return selected;
    }

    @Override public synchronized void start(Sink sink) {
        if (active) return;
        stopped = false;
        active = true;
        new Thread(() -> {
            try {
                UsbRoute.run(new Device(), sink, () -> stopped);
            } finally {
                synchronized (this) { active = false; }
            }
        }, "FM-1 USB audio").start();
    }

    @Override public void stop() { stopped = true; }

    private final class Device implements UsbRoute.Factory {
        private AudioDeviceInfo port;

        @Override public UsbRoute.Input open(int rate) throws IOException {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw new IOException("Разреши Android запись аудио с USB-входа.");
            checkDevice(context);
            AudioManager manager = context.getSystemService(AudioManager.class);
            AudioDeviceInfo selected = selectPort(manager);
            if (port != null && selected.getId() != port.getId()) throw new IOException(UsbRoute.DISCONNECTED);
            port = selected;
            if (!UsbRoute.supports(port.getSampleRates(), rate)) return null;

            int mask = AudioFormat.CHANNEL_IN_STEREO, format = AudioFormat.ENCODING_PCM_16BIT;
            int min = AudioRecord.getMinBufferSize(rate, mask, format);
            if (min <= 0) return null;
            boolean raw = Boolean.parseBoolean(manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
            int source = raw ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION;
            AudioRecord record;
            try {
                record = new AudioRecord.Builder()
                        .setAudioSource(source)
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                                .setEncoding(format).setChannelMask(mask).build())
                        .setBufferSizeInBytes(Math.max(min * 2, rate)) // at least 250 ms, stereo PCM16
                        .build();
            } catch (UnsupportedOperationException | IllegalArgumentException unsupported) {
                return null;
            }
            Session session = new Session(manager, record, port.getId(), rate, raw);
            boolean ready = false;
            try {
                if (record.getState() != AudioRecord.STATE_INITIALIZED) return null;
                if (!record.setPreferredDevice(port)) throw new IOException("Не удалось выбрать USB-вход FM-1.");
                session.begin();
                ready = true;
                return session;
            } finally {
                if (!ready) session.close();
            }
        }
    }

    private static final class Session implements UsbRoute.Input {
        private final AudioManager manager;
        private final AudioRecord record;
        private final int id, rate;
        private final boolean raw;
        private volatile boolean lost, armed;
        private boolean watchingDevices, watchingRoute;
        private int hardwareRate;
        private long nextConfigCheck;
        private final AudioDeviceCallback detach = new AudioDeviceCallback() {
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) {
                for (AudioDeviceInfo device : devices)
                    if (device.getId() == id) lost = true;
            }
        };
        private final AudioRouting.OnRoutingChangedListener changed = this::onRouteChanged;

        private void onRouteChanged(AudioRouting routing) {
            if (armed) {
                AudioDeviceInfo now = routing.getRoutedDevice();
                if (!usbInput(now) || now.getId() != id) lost = true;
            }
        }

        Session(AudioManager manager, AudioRecord record, int id, int rate, boolean raw) {
            this.manager = manager;
            this.record = record;
            this.id = id;
            this.rate = rate;
            this.raw = raw;
        }

        void begin() throws IOException {
            Handler handler = new Handler(Looper.getMainLooper());
            manager.registerAudioDeviceCallback(detach, handler);
            watchingDevices = true;
            record.addOnRoutingChangedListener(changed, handler);
            watchingRoute = true;
            record.startRecording();
            // Only a running AudioRecord can tell us which input Android actually used.
            long deadline = SystemClock.elapsedRealtime() + 300;
            while (record.getRoutedDevice() == null && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(10);
            armed = true;
            check(record.getRoutedDevice());
            checkClient(record.getFormat());
            // Allow asynchronous recording configuration to settle before rate selection.
            while (configuration() == null && SystemClock.elapsedRealtime() < deadline)
                SystemClock.sleep(10);
            verify();
            // Discard everything queued before the route was positively identified.
            short[] startup = new short[2 * record.getBufferSizeInFrames()];
            if (read(startup) < 0) throw new IOException(UsbRoute.DISCONNECTED);
            verify();
        }

        private AudioRecordingConfiguration configuration() {
            if (Build.VERSION.SDK_INT >= 29) return record.getActiveRecordingConfiguration();
            for (AudioRecordingConfiguration c : manager.getActiveRecordingConfigurations())
                if (c.getClientAudioSessionId() == record.getAudioSessionId()) return c;
            return null;
        }

        private void check(AudioDeviceInfo port) throws IOException {
            UsbRoute.checkRoute(id, port == null ? -1 : port.getId(), usbInput(port),
                    !lost && record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING);
        }

        private void checkClient(AudioFormat format) throws IOException {
            if (format.getSampleRate() != rate) throw new IOException(UsbRoute.BAD_FORMAT);
            UsbRoute.checkFormat(rate, format.getChannelCount(),
                    format.getEncoding() == AudioFormat.ENCODING_PCM_16BIT);
        }

        @Override public void verify() throws IOException {
            check(record.getRoutedDevice());
            // Bound the more expensive audio-service session queries, not the route checks.
            long now = SystemClock.elapsedRealtime();
            if (now < nextConfigCheck) return;
            nextConfigCheck = now + 200;
            AudioRecordingConfiguration c = configuration();
            if (c == null) {
                if (hardwareRate != 0) throw new IOException(UsbRoute.DISCONNECTED);
                return;
            }
            if (Build.VERSION.SDK_INT >= 29 && c.isClientSilenced())
                throw new IOException("Android отключил вход FM-1. Проверь доступ к записи аудио.");
            AudioDeviceInfo observed = c.getAudioDevice();
            if (observed != null) check(observed);
            checkClient(c.getClientFormat());
            AudioFormat hardware = c.getFormat();
            int actual = hardware.getSampleRate();
            UsbRoute.checkFormat(actual, hardware.getChannelCount(),
                    hardware.getEncoding() == AudioFormat.ENCODING_PCM_16BIT);
            if (hardwareRate != 0 && hardwareRate != actual)
                throw new IOException("Частота USB-входа изменилась. Запусти новую запись.");
            hardwareRate = actual;
        }

        @Override public int deviceRate() { return hardwareRate; }

        @Override public String details() {
            String input = hardwareRate == 0 ? "частота входа неизвестна" : "вход " + hardwareRate + " Гц";
            String resampled = hardwareRate != 0 && hardwareRate != rate ? " · пересчёт Android" : "";
            return "USB · " + UsbRoute.PRODUCT + " #" + id + " · " + input + " · WAV " + rate
                    + " Гц · PCM16 стерео" + resampled + (raw ? " · UNPROCESSED" : " · VOICE_RECOGNITION");
        }

        @Override public int read(short[] data) {
            return record.read(data, 0, data.length, AudioRecord.READ_NON_BLOCKING);
        }

        @Override public void close() {
            armed = false;
            try {
                if (watchingRoute) record.removeOnRoutingChangedListener(changed);
                if (watchingDevices) manager.unregisterAudioDeviceCallback(detach);
                if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
            } finally {
                record.release();
            }
        }
    }
}
