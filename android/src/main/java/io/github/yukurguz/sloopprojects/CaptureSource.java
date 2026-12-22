// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import java.io.IOException;

/** Start/stop from the main thread. A source serializes all callbacks on
 * its worker and calls ended once, including after cancellation/error. */
interface CaptureSource {
    interface Sink {
        void format(int sampleRate,int channels,String details) throws IOException;
        void pcm(short[] data,int offset,int count) throws IOException;
        void gap(long frames) throws IOException;
        void ended(String error);
    }
    void start(Sink sink);
    void stop();
}
