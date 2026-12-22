# Offline rendering on a PC

Build on Linux or WSL with GCC, binutils and Bash, from the repository root.

```sh
bash host/studio.sh
build/studio/bounce/studio example.s3p take01 --bank assets/samples.bin
build/studio/bounce/studio example.s3p take02 --bank assets/samples.bin --loop 8 --tail-ms 3000
```

The output directory must be new. A successful export returns zero and
writes eight stereo PCM16 WAV files and a manifest. Discard an incomplete
directory after cancellation, any error or lack of disk space. Start every
file at the same position. Keep the leading silence.

* 01–05 are the five track buses in panel order, after track processing.
* 06 and 07 contain the shared Delay and Reverb returns, wet only.
* 08 is the USB MASTER reference with the virtual volume knob at 512/1023
  and speaker low cut disabled. Mute it when mixing the seven stems.
  Common processing such as chorus, texture, dynamics and limiting means
  a sum of stems can differ from the reference.

By default the saved song starts at its first line and plays once. Without
a song, the saved patterns loop for the length of the longest pattern
rounded up to bars. Use `--song` to require a song, or `--loop 1` through
`--loop 1024` to play the selected patterns even if the project has a song.
The last downbeat of the requested interval is excluded. The transport
then stops and the same voices and effects continue for `--tail-ms` (default
8000, range 0–30000). The sequencer keeps its native fixed-point clock.
Music and tail round up to 64-frame blocks. The WAV header uses 44118 Hz
for the source clock of 24000000/544 samples per second. No resampling.

This is a fresh performance of saved data. It cannot include unsaved
changes, live keys, MIDI input, improvised moves or pre-existing effect
tails. The known factory sample bank is optional for synth-only projects.
External instrument banks, user kits, custom samples and projects that
need these resources are unsupported. The renderer checks active patches
during playback and may abort on a later pattern change.

The CLI and the Android wrapper call the same API in `studio_render.h`.
No firmware image, MIDI device or physical FM-1 is used. The render path
uses the firmware's sequencer callbacks, two voice partitions executed in
sequence, wet tap, mixer and 80 silent warmup blocks. It has no real-time
deadline. Private instrument state is reset between exports in the five
studio translation units. The firmware build never compiles these wrappers.
Matching the host twin requires the same source, factory bank, fresh
synth state, warmup, transport choices and clock. A previous performance
can leave different random generator, filter and smoothing state. A PC
comparison makes no guarantee of bit-exact playback across different
processors or when voices share state in concurrent execution.

## Verification

Run `bash host/studio.sh --test` for a fresh synthetic project per engine.
This checks all fourteen instruments, complete repeat after cancellation,
re-entry protection, missing sample resources and the duration limits.
For a controlled twin run use `python3 host/studio_check.py OUT TWIN --preroll N`.
`OUT` is the CLI output directory. `TWIN` contains the signed 14-channel PCM16
prepack capture `reference.pcm` and signed stereo USB data in 32-bit words
`master.pcm`. `N` is the number of pre-PLAY frames in the prepack capture.
The USB data must start at PLAY. Use the same project, initialization, length
and transport boundaries on both sides. The check makes no time alignment
or loudness adjustments.

## A saved melody for practice

`studio_clip` reads the current pattern of one of the four melodic panel
tracks. It uses the same checked project reader and exclusive lock as the
renderer. It does not initialise playback or require a sample bank. The
result is a single-track SMF type 0 at 384 PPQN with the project tempo and
4/4 time. Output is returned only for a complete valid clip. Empty patterns
return `STUDIO_EMPTY`, so a caller can offer another track.

The clip represents the notes as written, including chords, velocity,
microtiming, lengths stored per note and the track clock division.
Stored notes beyond a shortened pattern are skipped. A release crossing the
end is preserved. Identical simultaneous pitches share one attack, and a
repeated pitch ends the preceding note first. The clip includes written
conditional notes regardless of performance mute or chance. It excludes
song changes, ratchet generation, playback quantization, swing, track gate
scaling, accent and glide processing, effects, patches and parameter locks.
