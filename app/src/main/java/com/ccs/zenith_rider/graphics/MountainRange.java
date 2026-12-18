package com.ccs.zenith_rider.graphics;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import com.ccs.zenith_rider.physics.FastRandom;

/** Each pair of faces meets at a summit and shares a pass with its neighbour. */
final class MountainRange {
    private static final int SIDE = 32;
    private final float[] x = new float[SIDE * 2 + 1];
    private final float[] y = new float[SIDE * 2 + 1];
    private final Path rock = new Path();
    private final Path west = new Path();
    private final Path east = new Path();
    private final Path snow = new Path();

    private final boolean distant;
    private int lastSeed = -1;
    private float origin, end, lastHeight;
    private float shift;
    private float bottom;

    MountainRange(boolean distant) {
        this.distant = distant;
    }

    /** Only rebuild the outlines when another peak enters view. Lighting changes every frame. */
    float prepare(float width, float height, float offset, int seed) {
        if (seed == lastSeed && height == lastHeight && offset >= origin && offset + width <= end) {
            shift = origin - offset;
            return bottom;
        }
        final float span = distant ? 940f : 660f;
        final int first = (int) Math.floor(offset / span);
        final int last = (int) Math.floor((offset + width) / span);
        lastSeed = seed;
        lastHeight = height;
        origin = first * span;
        end = (last + 1) * span;
        shift = origin - offset;
        bottom = 0f;
        rock.rewind();
        west.rewind();
        east.rewind();
        snow.rewind();
        rock.moveTo(0f, height);
        for (int k = first; k <= last; k++) {
            int q = seed + k * 173;
            x[0] = k * span - origin;
            x[SIDE] = x[0] + span * (0.28f + 0.44f * FastRandom.hash(q + 1));
            x[2 * SIDE] = (k + 1) * span - origin;
            float base = height * (distant ? 0.49f : 0.59f);
            y[0] = base - 64f * FastRandom.hash(q);
            y[2 * SIDE] = base - 64f * FastRandom.hash(q + 173);
            y[SIDE] = base - (distant ? 130f : 94f)
                    - (distant ? 126f : 108f) * FastRandom.hash(q + 2);

            // Displace the middle of successively shorter stretches. The same rocks stay on
            // the horizon as the camera pans, including where two cells meet.
            float relief = distant ? 112f : 90f;
            for (int step = SIDE / 2; step > 0; step /= 2) {
                for (int i = step; i < 2 * SIDE; i += step * 2) {
                    float t = 0.39f + 0.22f * FastRandom.hash(q + 80 + i);
                    x[i] = x[i - step] + (x[i + step] - x[i - step]) * t;
                    y[i] = y[i - step] + (y[i + step] - y[i - step]) * t
                            + relief * (FastRandom.hash(q + 7 + i) - 0.43f);
                }
                relief *= 0.55f;
            }
            for (int i = k == first ? 0 : 1; i <= 2 * SIDE; i++) {
                rock.lineTo(x[i], y[i]);
                bottom = Math.max(bottom, y[i] + 2f);
            }
            float tilt = (FastRandom.hash(q + 3) - 0.5f) * 0.88f;
            face(west, -1, tilt, q + 17, base);
            face(east, 1, tilt, q + 71, base);
        }
        rock.lineTo(x[2 * SIDE], height);
        rock.close();
        return bottom;
    }

    void draw(Canvas c, Paint fill, int stone, int ice, float lightX, float power) {
        c.save();
        c.translate(shift, 0f);
        fill.setColor(stone);
        c.drawPath(rock, fill);
        float light = (distant ? 0.38f : 0.24f) * (0.35f + 0.65f * power);
        float bias = lightX * 0.83f;
        fill.setColor(EnvironmentPalette.lerpColor(stone, ice, light * (1f - bias)));
        c.drawPath(west, fill);
        fill.setColor(EnvironmentPalette.lerpColor(stone, ice, light * (1f + bias)));
        c.drawPath(east, fill);
        fill.setColor(EnvironmentPalette.withAlpha(ice, (int) (light * 156f)));
        c.drawPath(snow, fill);
        c.restore();
    }

    /** Snow runs down the gullies in broken tongues, thinning towards the low passes. */
    private void face(Path flank, int dir, float tilt, int seed, float base) {
        flank.moveTo(x[SIDE], y[SIDE]);
        snow.moveTo(x[SIDE], y[SIDE]);
        for (int j = 1; j <= SIDE; j++) {
            int i = SIDE + dir * j;
            flank.lineTo(x[i], y[i]);
            snow.lineTo(x[i], y[i]);
        }
        for (int j = SIDE; j >= 0; j--) {
            int i = SIDE + dir * j;
            float t = j / (float) SIDE;
            float run = Math.max(0f, base + 52f - y[i]) * (1f - t);
            float rib = FastRandom.hash(seed + j * 23);
            float depth = run * (0.34f + 0.80f * FastRandom.hash(seed + j / 4) + 0.3f * rib);
            float slope = tilt + dir * t * 0.83f;
            flank.lineTo(x[i] + depth * slope, y[i] + depth);
            float cap = Math.min(depth, run * (0.035f + rib * rib * 0.55f));
            snow.lineTo(x[i] + cap * slope, y[i] + cap);
        }
        flank.close();
        snow.close();
    }
}
