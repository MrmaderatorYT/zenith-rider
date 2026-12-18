package com.ccs.zenith_rider.graphics;

import android.graphics.Path;

import com.ccs.zenith_rider.physics.FastRandom;

/** Reusable spruce outlines in local coordinates, rooted at (0, 0) with a 200-unit crown. */
final class FirSilhouette {
    final Path needles = new Path();
    final Path leftSnow = new Path();
    final Path rightSnow = new Path();

    FirSilhouette(int seed) {
        FastRandom r = new FastRandom(seed);
        float spread = r.range(24f, 42f);
        int tiers = 10 + r.nextInt(6);
        float step = r.range(135f, 159f) / tiers;
        float tip = r.range(-4f, 4f);
        for (int dir = -1; dir <= 1; dir += 2) {
            Path snow = dir < 0 ? leftSnow : rightSnow;
            needles.moveTo(tip, -200f);
            float phase = r.range(0f, step * 0.62f);
            for (int j = 0; j < tiers; j++) {
                float u = (j + 1f) / tiers;
                float y = -189f + phase + step * j + r.range(-2f, 2f);
                float x = tip * (1f - u);
                float reach = dir * (5f + spread * u) * r.range(0.66f, 1.18f);
                float drop = step * r.range(0.63f, 1.10f) + Math.abs(reach) * 0.25f;
                float bx = x + reach;
                float by = y + drop;
                // A sagging bough, split at the tip, with a gap up to the next whorl.
                needles.lineTo(x + reach * 0.55f, y + drop * 0.30f);
                needles.lineTo(x + reach * 0.46f, y + drop * 0.06f);
                needles.quadTo(x + reach * 0.73f, by - 2f, bx, by - 2f);
                needles.lineTo(x + reach * 0.84f, by - 1f);
                needles.lineTo(bx + dir * 1.6f, by + r.range(0f, 3f));
                needles.lineTo(x + reach * 0.55f, by - 2f);
                needles.lineTo(x + reach * 0.68f, by + 1f);
                needles.lineTo(x + reach * r.range(0.09f, 0.40f), y + step * 0.62f);
                if (r.nextFloat() < 0.78f) {
                    snow.moveTo(x + reach * 0.19f, y - 2f);
                    snow.quadTo(x + reach * 0.61f, y + 1f, bx, by - 2f);
                    snow.lineTo(x + reach * 0.66f, by - r.range(2f, 5f));
                    snow.lineTo(x + reach * 0.74f, by - 1f);
                    snow.quadTo(x + reach * 0.47f, by - 3f, x + reach * 0.19f, y - 2f);
                }
            }
            needles.lineTo(0f, -189f + phase + step * tiers);
            needles.close();
        }
        // Both halves run from the tip downwards, so their winding differs. Unite the trunk
        // once here to prevent an overlap from cutting a bright seam through the needles.
        Path trunk = new Path();
        trunk.moveTo(tip, -200f);
        trunk.lineTo(3.2f, 10f);
        trunk.lineTo(-3.2f, 10f);
        trunk.close();
        needles.op(trunk, Path.Op.UNION);
    }
}
