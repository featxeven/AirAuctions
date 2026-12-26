package com.ftxeven.airauctions.core.animation;

import java.util.List;
import java.util.SplittableRandom;

// frames shown one after another, each for 'interval' ticks
public record Animation(List<String> frames,
                        int interval,
                        Mode mode) {

    // the loop count of a tag that has none
    static final int FOREVER = -1;

    public enum Mode {
        LOOP,
        PING_PONG, // forwards, then backwards
        RANDOM
    }

    public Animation {
        frames = List.copyOf(frames);
        interval = Math.max(1, interval);
    }

    boolean moves() {
        return frames.size() > 1;
    }

    // the ticks 'loops' of it take
    long length(int loops) {
        return (long) loops * cycle() * interval;
    }

    // what shows 'elapsed' ticks in, settling once 'loops' are over. RANDOM picks are the same for the same 'seed'
    String frame(String seed,
                 long elapsed,
                 int loops) {
        if (!moves()) {
            return frames.isEmpty() ? "" : frames.getFirst();
        }

        long step = elapsed / interval;

        if (loops != FOREVER && step >= (long) loops * cycle()) {
            return frames.get(mode == Mode.PING_PONG ? 0 : frames.size() - 1);
        }

        return frames.get(switch (mode) {
            case LOOP -> (int) (step % frames.size());
            case PING_PONG -> {
                int position = (int) (step % cycle());
                yield Math.min(position, cycle() - position);
            }
            case RANDOM -> new SplittableRandom(seed.hashCode() * 31L + step).nextInt(frames.size());
        });
    }

    // the steps of one loop
    private int cycle() {
        return mode == Mode.PING_PONG ? 2 * (frames.size() - 1) : frames.size();
    }
}