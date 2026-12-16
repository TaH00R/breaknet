package io.github.tah00r.breaknet.playground;

import java.util.ArrayDeque;
import java.util.List;
import java.util.function.LongSupplier;

final class CircuitBreaker {
    enum State { CLOSED, OPEN, HALF_OPEN }
    record Transition(long time, State state) {}
    record Snapshot(State state, List<Transition> transitions) {}

    private final int threshold;
    private final long cooldown;
    private final LongSupplier clock;
    private final ArrayDeque<Transition> transitions = new ArrayDeque<>();
    private State state = State.CLOSED;
    private long generation;
    private long opened;
    private int failures;

    CircuitBreaker(int threshold, long cooldown, LongSupplier clock) {
        this.threshold = threshold;
        this.cooldown = cooldown;
        this.clock = clock;
    }

    synchronized long acquire() {
        if (state == State.HALF_OPEN) return -1;
        if (state == State.OPEN) {
            if (clock.getAsLong() - opened < cooldown) return -1;
            transition(State.HALF_OPEN);
        }
        return generation;
    }

    synchronized void complete(long ticket, boolean success) {
        if (ticket != generation) return;
        if (success) {
            failures = 0;
            if (state == State.HALF_OPEN) transition(State.CLOSED);
        } else if (state == State.HALF_OPEN || ++failures >= threshold) {
            opened = clock.getAsLong();
            transition(State.OPEN);
        }
    }

    private void transition(State next) {
        generation++;
        state = next;
        if (transitions.size() == 128) transitions.removeFirst();
        transitions.add(new Transition(clock.getAsLong(), next));
    }

    synchronized Snapshot snapshot() {
        return new Snapshot(state, List.copyOf(transitions));
    }
}
