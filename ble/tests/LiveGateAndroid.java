// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Exercise the unmodified Android protocol over the real C dispatcher.
 * Only the radio wire and physical controls are simulated. */
public final class LiveGateAndroid implements Protocol.Wire, Protocol.Audio, AutoCloseable {
    private final Process peer;
    private final BufferedReader in;
    private final PrintStream out;
    private final Protocol p = new Protocol(this);
    private final List<Integer> ops = new ArrayList<>();
    private final boolean audio;
    private byte[] reply;

    private LiveGateAndroid(String path, boolean audio) throws IOException {
        this.audio = audio;
        String[] cmd = File.separatorChar=='\\'
                ? new String[]{"wsl.exe", "-d", "Ubuntu-22.04", "--", path} : new String[]{path};
        peer = new ProcessBuilder(cmd).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in = peer.inputReader(StandardCharsets.US_ASCII);
        out = new PrintStream(peer.getOutputStream(), true, StandardCharsets.US_ASCII);
    }
    private String exchange(String line) throws IOException {
        out.println(line);
        String answer = in.readLine();
        if (answer==null) throw new IOException("Gate peer exited");
        return answer;
    }
    @Override public void write(byte[] q) throws IOException {
        assert reply==null && q.length>=2 && q.length<=20;
        ops.add(q[1]&255);
        reply = HexFormat.of().parseHex(exchange(HexFormat.of().formatHex(q)));
    }
    @Override public byte[] read() {
        byte[] r = reply;
        reply = null;
        return r;
    }
    @Override public boolean audioPresent() { return audio; }
    @Override public void subscribe(Consumer<byte[]> packets) { throw new AssertionError(); }
    @Override public void unsubscribe() { throw new AssertionError(); }
    @Override public void close() throws Exception {
        out.close();
        in.close();
        if (!peer.waitFor(5, TimeUnit.SECONDS)) {
            peer.destroyForcibly();
            throw new IOException("Gate peer did not stop");
        }
        if (peer.exitValue()!=0) throw new IOException("Gate peer failed");
    }
    private void ready() throws Exception {
        Protocol.State state=p.status();
        assert state.phase==Protocol.READY && state.error==0;
    }
    private enum Stop { EXPIRED, DISCONNECT, RECONNECT, FRESH_AUTH, FLOOD }
    private void interruptedStart(Stop cause, String profile, boolean btBreak) throws Exception {
        p.auth("123456");
        String epoch=exchange("!epoch");
        assert exchange("!home").equals("starting");
        String writes=exchange("!nor"), saved=exchange("!flashcrc");
        // connection(0) itself advances the mailbox epoch, even before a new phone arrives.
        String failure=btBreak ? (cause==Stop.EXPIRED ? "BT AUTH LOST" : "BT LINK CHANGED") : "BT LINK LOST";
        if (cause==Stop.FLOOD) {
            failure="BT BUSY";
            assert exchange("!storm").equals(failure);
        } else if (cause==Stop.DISCONNECT) {
            // Interrupt after the last pump but before masking.
            assert exchange("!lost").equals(failure);
            assert !exchange("!epoch").equals(epoch);
        } else {
            boolean expired=cause==Stop.EXPIRED;
            exchange(expired ? "!a45" : "!d");
            assert exchange("!epoch").equals(epoch)==expired;
            try {
                p.status();
                throw new AssertionError("Authorization survived disconnect or expiry");
            } catch (Protocol.Fault e) { assert e.code==1; } // LK_DENIED
            if (cause==Stop.FRESH_AUTH) {
                p.auth("123456"); // Synthetic PIN remains fixed across generations.
                ready();
                assert p.savedCode().isEmpty();
            }
            assert exchange("!go").equals(failure);
        }
        assert exchange("!nor").equals(writes) && exchange("!flashcrc").equals(saved);
        System.out.println("PASS "+profile+" rf_handoff_check: blocked "+cause+(btBreak ? " - "+failure : ""));
    }
    private void run(boolean solo, boolean stages, String profile) throws Exception {
        String epoch=exchange("!epoch"), writes=exchange("!nor"), saved=solo ? null : exchange("!flashcrc");
        if (solo) assert writes.equals("0");
        assert exchange("!home").equals("blocked");
        // Exact order used by LiveService.auth, including optional audio.
        p.auth("123456"); // Synthetic fixture in live_transfer_peer.c
        assert p.live() && p.probeExtras();
        assert p.probeSet()==Protocol.SET_MAX && !p.setActive();
        assert !p.probeAudio();
        assert p.savedCode().isEmpty() && p.mix()==null;
        assert ops.equals(audio ? List.of(1,12,14,18,16,2,15) : List.of(1,12,14,18,2,15));
        try {
            p.train((byte)1);
            throw new AssertionError("Lesson before HOME");
        } catch (Protocol.Fault e) { assert e.code==Protocol.BUSY; }
        try {
            p.readForReplacement(n->{throw new AssertionError();},()->false,true);
            throw new AssertionError("Transfer before HOME");
        } catch (Protocol.Fault e) { assert e.code==Protocol.BUSY; }
        // Two keepalive paths in LiveService, each over several 45 s leases.
        for (int i=0;i<12;i++) {
            exchange("!a10");
            assert p.probeSet()==Protocol.SET_MAX;
        }
        for (int i=0;i<6;i++) {
            exchange("!a20");
            ready();
        }
        assert exchange("!epoch").equals(epoch) && exchange("!nor").equals(writes);
        if (solo) {
            // Only the fixture creates flash data here. While bringing up
            // the other subsystems the phone still sees the same restricted link.
            assert exchange("!home").equals("starting");
            writes=exchange("!nor");
            saved=exchange("!flashcrc");
            if (stages) assert exchange("!checks").equals("waiting");
            ready();
            assert p.savedCode().isEmpty() && p.mix()==null;
            assert exchange("!go").equals("music");
        } else {
            assert exchange("!home").equals("music");
        }
        ready();
        assert p.savedCode().equals(saved) && !saved.isEmpty();
        byte[] project = p.get(n->{});
        assert Protocol.code(project).equals(saved);
        byte[] mix = new byte[17];
        for (int i=0;i<mix.length;i++) mix[i]=(byte)(i*11);
        exchange("!mix "+HexFormat.of().formatHex(mix));
        assert Arrays.equals(p.mix(),mix);
        byte[] snapshot=p.train((byte)1);
        assert snapshot.length==11 && (snapshot[0]&255)==128;
        ready();
        assert Arrays.equals(p.mix(),mix);
        assert p.train((byte)3).length==0;
        ready();
        assert ops.stream().filter(op->op==1).count()==1;
        assert exchange("!epoch").equals(epoch) && exchange("!nor").equals(writes);
        assert exchange("!flashcrc").equals(saved);
        System.out.printf("PASS Protocol.java + %s C: %s, 240 s simulated keepalive, "
                +"HOME with one AUTH and unchanged epoch, %d B CRC OK, mix and TRAIN, %s.%n",
                profile, audio ? "optional OP16 invalid" : "no audio characteristic",
                project.length,solo ? "no client flash writes" : "no flash writes");
    }
    public static void main(String[] args) throws Exception {
        if (!LiveGateAndroid.class.desiredAssertionStatus()) throw new AssertionError("Run with -ea");
        boolean core=args.length>1 && args[1].equals("--core");
        boolean btBreak=core || (args.length>1 && args[1].equals("--break"));
        boolean stages=btBreak || (args.length>1 && args[1].equals("--stages"));
        boolean solo=stages || (args.length>1 && args[1].equals("--solo"));
        String profile=core ? "BT Core" : btBreak ? "BT Break" : stages ? "BT Stages" : solo ? "BT Solo" : "BT Gate";
        for (boolean audio : new boolean[]{false,true}) {
            try (LiveGateAndroid test = new LiveGateAndroid(args[0],audio)) { test.run(solo,stages,profile); }
        }
        if (stages) System.out.println("PASS queued Android HEARTBEAT and INFO at both interim checks: OK then BUSY");
        if (solo) for (Stop cause : Stop.values()) {
            try (LiveGateAndroid test = new LiveGateAndroid(args[0],false)) { test.interruptedStart(cause,profile,btBreak); }
        }
        if (solo) System.out.println("PASS rf_handoff_check: final pending QUICK rejected before music");
        System.out.println("PC only. JVM "+Runtime.version().feature()+", synthetic panel/radio/NOR.");
    }
}
