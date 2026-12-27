package com.autorecorder;

import java.util.ArrayList;
import java.util.List;

/** 안드로이드 없이 실행하는 누름 판정 시험. */
public class LongPressTest {
    static Runnable pending;
    static final List<String> log = new ArrayList<String>();

    static LongPress create() {
        pending = null;
        log.clear();
        return new LongPress(new LongPress.Scheduler() {
            public void post(Runnable r, long ms) { pending = r; }
            public void cancel(Runnable r) { if (pending == r) pending = null; }
        }, new LongPress.Listener() {
            public void onShortPress(int d) { log.add("short " + d); }
            public void onLongPress() { log.add("long"); }
        });
    }

    static void elapse() {
        Runnable r = pending;
        pending = null;
        if (r != null) r.run();
    }

    static void expect(String expected) {
        if (!log.toString().equals(expected)) throw new AssertionError(expected + " != " + log);
    }

    public static void main(String[] args) {
        LongPress p = create();
        p.down(1); p.up(); elapse();
        expect("[short 1]");

        p = create();
        p.down(-1); p.down(-1); elapse(); p.down(-1); elapse(); p.up();
        expect("[long]");

        p = create();
        p.down(1); p.cancel(); elapse(); p.up();
        expect("[]");

        p = create();
        p.down(1); p.down(-1); p.up();
        expect("[short -1]");

        System.out.println("OK");
    }
}
