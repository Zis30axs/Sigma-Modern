package com.mentalfrostbyte.jello.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;

/** Render-thread layout of the enabled module list. Heights and offsets are measured in full rows. */
public final class ArrayListMotion<T> {
    public record Row<T>(T entry, float offset, float height, float alpha) {}

    private static final long DRAW_GAP = 250_000_000L;
    private static final float OPEN_SECONDS = 0.19F;
    private static final float SETTLE_SECONDS = 0.16F;
    private static final float CLOSE_SECONDS = 0.22F;
    private static final float OVERSHOOT = 0.18F;

    private final IdentityHashMap<T, Track<T>> tracks = new IdentityHashMap<>();
    private List<Track<T>> order = new ArrayList<>();
    private List<T> lastListed = List.of();
    private List<Row<T>> snapshot = List.of();
    private long lastDraw;
    private boolean initialized;
    private boolean moving;

    /** Receives the distinct, currently enabled entries in display order. Includes departing entries until closed. */
    public List<Row<T>> update(List<T> listed, Comparator<? super T> displayOrder, long nowNanos, boolean animate) {
        boolean snap = !animate || !initialized || nowNanos - lastDraw > DRAW_GAP || nowNanos < lastDraw;
        initialized = true;
        lastDraw = nowNanos;
        boolean changed = !sameEntries(listed);
        if (!changed && !moving) return snapshot;

        if (snap) {
            tracks.clear();
            order.clear();
            for (T entry : listed) {
                Track<T> track = new Track<>(entry);
                track.open = true;
                track.height = 1F;
                tracks.put(entry, track);
                order.add(track);
            }
        } else {
            for (Track<T> track : order) track.sample(nowNanos);
            if (changed) changeEntries(listed, nowNanos);
        }
        if (changed) lastListed = List.copyOf(listed);
        // The live entries are already sorted. A retiring entry can belong on either side of a new entry,
        // and its displayed width or the selected sort can still change before its animation finishes.
        if (order.size() > listed.size()) {
            order.sort((a, b) -> displayOrder.compare(a.entry, b.entry));
        }

        float offset = 0F;
        moving = false;
        var rows = new ArrayList<Row<T>>(order.size());
        var iterator = order.iterator();
        while (iterator.hasNext()) {
            Track<T> track = iterator.next();
            if (!track.open && !track.moving) {
                iterator.remove();
                tracks.remove(track.entry);
                continue;
            }
            rows.add(new Row<>(track.entry, offset, track.height, Math.min(1F, track.height)));
            offset += track.height;
            moving |= track.moving;
        }
        snapshot = List.copyOf(rows);
        return snapshot;
    }

    public void clear() {
        tracks.clear();
        order.clear();
        lastListed = List.of();
        snapshot = List.of();
        initialized = false;
        moving = false;
    }

    private boolean sameEntries(List<T> listed) {
        if (listed.size() != lastListed.size()) return false;
        for (int i = 0; i < listed.size(); i++) {
            if (listed.get(i) != lastListed.get(i)) return false;
        }
        return true;
    }

    private void changeEntries(List<T> listed, long now) {
        for (Track<T> track : order) track.listed = false;
        var next = new ArrayList<Track<T>>(Math.max(order.size(), listed.size()));
        for (T entry : listed) {
            Track<T> track = tracks.computeIfAbsent(entry, Track::new);
            track.listed = true;
            track.target(true, now);
            next.add(track);
        }
        for (Track<T> track : order) {
            if (!track.listed) {
                track.target(false, now);
                next.add(track);
            }
        }
        order = next;
    }

    private static final class Track<T> {
        final T entry;
        boolean listed, open, moving;
        float height, velocity;
        float from, peak, tangent, duration;
        long started;

        Track(T entry) {
            this.entry = entry;
        }

        void target(boolean open, long now) {
            if (this.open == open) return;
            this.open = open;
            started = now;
            from = height;
            peak = open ? 1F + OVERSHOOT * Math.max(0F, 1F - from) : 0F;
            float distance = Math.min(1F, Math.abs((open ? 1F : 0F) - from));
            duration = (open ? OPEN_SECONDS : CLOSE_SECONDS) * (0.45F + 0.55F * distance);
            // Keep the incoming velocity on reversal. Clamp the first Bézier control point so even a rapid
            // succession of toggles cannot pull the layout below zero or throw its lower edge past the peak.
            tangent = 3F * (Math.clamp(from + velocity * duration / 3F, 0F, 1F + OVERSHOOT) - from);
            moving = from != peak || peak != (open ? 1F : 0F) || tangent != 0F;
        }

        void sample(long now) {
            if (!moving) return;
            float elapsed = (now - started) * 1.0e-9F;
            if (elapsed < duration) {
                curve(from, peak, tangent, elapsed / duration, duration);
            } else if (open && peak > 1F && elapsed < duration + SETTLE_SECONDS) {
                curve(peak, 1F, 0F, (elapsed - duration) / SETTLE_SECONDS, SETTLE_SECONDS);
            } else {
                height = open ? 1F : 0F;
                velocity = 0F;
                moving = false;
            }
        }

        // Cubic Hermite segment with a specified starting tangent and a stationary end.
        void curve(float start, float end, float startTangent, float t, float seconds) {
            float remaining = 1F - t;
            height = start + (end - start) * (t * t * (3F - 2F * t)) + startTangent * t * remaining * remaining;
            height = Math.clamp(height, 0F, 1F + OVERSHOOT);
            velocity = remaining * (6F * t * (end - start) + (1F - 3F * t) * startTangent) / seconds;
        }
    }
}
