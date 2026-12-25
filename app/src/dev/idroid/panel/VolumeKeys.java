// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Android keeps the power key. Both volume buttons together take an iOS screenshot. */
abstract class VolumeKeys implements Runnable {
    static final int CHORD_MS = 150;
    static final int TRIPLE_MS = 450;
    // HID Usage Tables, Consumer page.
    static final int POWER = 0x30, VOLUME_UP = 0xE9, VOLUME_DOWN = 0xEA;

    abstract void delay(boolean start);
    abstract void key(int usage, boolean down);
    // One outbox entry. Negative usages release the key.
    abstract void chord(int... changes);
    long now() { return System.nanoTime() / 1_000_000L; }

    private enum State { IDLE, PENDING, VOLUME, SCREENSHOT, DRAIN }
    private State state = State.IDLE;
    private boolean upHeld, downHeld;
    private boolean lastTapUp;
    private long lastTapAt;
    private int tapCount;

    void handle(boolean up, boolean down, boolean canceled, boolean defer) {
        if ((up ? upHeld : downHeld) == down) return;
        if (up) upHeld = down; else downHeld = down;
        if (state == State.DRAIN) {
            if (!upHeld && !downHeld) state = State.IDLE;
            return;
        }
        if (state == State.PENDING) delay(false);
        if (!down) {
            if (state == State.PENDING && !canceled) {
                if (defer && recordTapIsTriple(up)) {
                    chord(POWER, -POWER, POWER, -POWER, POWER, -POWER);
                } else {
                    int usage = up ? VOLUME_UP : VOLUME_DOWN;
                    chord(usage, -usage);
                }
            } else {
                release(up);
            }
            state = upHeld || downHeld ? State.DRAIN : State.IDLE;
        } else if (upHeld && downHeld) {
            tapCount = 0;
            // A late second button can arrive after volume has started. Never leave
            // volume down held with power: iOS would show its emergency slider.
            if (state == State.VOLUME && !up) {
                key(POWER, true);  // volume up is already down
            } else if (state == State.VOLUME) {
                // Switch to volume up before pressing power, as in the up-first case.
                // Keep the writer from draining the release on its own (#4656).
                chord(-VOLUME_DOWN, VOLUME_UP, POWER);
            } else {
                chord(POWER, VOLUME_UP);
            }
            state = State.SCREENSHOT;
        } else {
            // A lone volume press would put the volume indicator in the screenshot (#2481).
            state = State.PENDING;
            if (defer) delay(true); else run();
        }
    }

    private boolean recordTapIsTriple(boolean up) {
        long t = now();
        if (tapCount > 0 && lastTapUp == up && (t - lastTapAt) <= TRIPLE_MS) {
            tapCount++;
        } else {
            tapCount = 1;
            lastTapUp = up;
        }
        lastTapAt = t;
        if (tapCount == 3) {
            tapCount = 0;
            return true;
        }
        return false;
    }

    @Override public void run() {
        if (state != State.PENDING) return;
        tapCount = 0;
        state = State.VOLUME;
        key(upHeld ? VOLUME_UP : VOLUME_DOWN, true);
    }

    private void release(boolean up) {
        if (state == State.SCREENSHOT) chord(-VOLUME_UP, -POWER);
        if (state == State.VOLUME) key(up ? VOLUME_UP : VOLUME_DOWN, false);
    }

    void cancel() {
        if (state == State.PENDING) delay(false);
        release(upHeld);
        upHeld = downHeld = false;
        tapCount = 0;
        state = State.IDLE;
    }
}
