package com.autorecorder;

/**
 * 누름/뗌 신호에서 짧게 누름과 길게 누름을 구분한다.
 * 길게 누름은 떼기를 기다리지 않고 DELAY_MS가 지나면 바로 실행한다.
 */
final class LongPress {
    static final long DELAY_MS = 1000;

    interface Scheduler {
        void post(Runnable r, long delayMs);
        void cancel(Runnable r);
    }

    interface Listener {
        void onShortPress(int direction);
        void onLongPress();
    }

    private final Scheduler scheduler;
    private final Listener listener;
    private int held; // 0: 누르고 있지 않음, +1: 위, -1: 아래
    private boolean fired;

    private final Runnable timeout = new Runnable() {
        @Override
        public void run() {
            if (held != 0 && !fired) {
                fired = true;
                listener.onLongPress();
            }
        }
    };

    LongPress(Scheduler scheduler, Listener listener) {
        this.scheduler = scheduler;
        this.listener = listener;
    }

    /** 누르고 있는 동안 반복해서 들어오는 신호는 무시한다. */
    void down(int direction) {
        if (held == direction) return;
        cancel();
        held = direction;
        scheduler.post(timeout, DELAY_MS);
    }

    void up() {
        int direction = held;
        boolean wasLong = fired;
        cancel();
        if (direction != 0 && !wasLong) listener.onShortPress(direction);
    }

    boolean isHeld() {
        return held != 0;
    }

    void cancel() {
        scheduler.cancel(timeout);
        held = 0;
        fired = false;
    }
}
